package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.updatedataproduct;

import com.fasterxml.jackson.databind.JsonNode;
import org.opendatamesh.platform.git.exceptions.GitException;
import org.opendatamesh.platform.git.model.Repository;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.BlueprintType;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.BlueprintRepo;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.entities.BlueprintVersion;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.entities.ManifestSpec;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintGitNamingConventions;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.instantiate.SourceRepositoryDto;
import org.opendatamesh.platform.pp.blueprint.exceptions.BadRequestException;
import org.opendatamesh.platform.pp.blueprint.exceptions.InternalException;
import org.opendatamesh.platform.pp.blueprint.exceptions.NotFoundException;
import org.opendatamesh.platform.pp.blueprint.utils.usecases.UseCase;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

class UpdateDataProductFromBlueprintVersion implements UseCase {

    static final String PARENT_SOURCE_ID = "__parent__";

    private final UpdateDataProductCommand command;
    private final UpdateDataProductPresenter presenter;
    private final UpdateDataProductPersistencyOutboundPort persistencyPort;
    private final UpdateDataProductManifestOutboundPort manifestPort;
    private final UpdateDataProductTemplatingOutboundPort templatingPort;
    private final UpdateDataProductGitOutboundPort gitPort;
    private final UpdateCheckpointResolver checkpointResolver;

    private final List<String> warnings = new ArrayList<>();

    UpdateDataProductFromBlueprintVersion(
            UpdateDataProductCommand command,
            UpdateDataProductPresenter presenter,
            UpdateDataProductPersistencyOutboundPort persistencyPort,
            UpdateDataProductManifestOutboundPort manifestPort,
            UpdateDataProductTemplatingOutboundPort templatingPort,
            UpdateDataProductGitOutboundPort gitPort) {
        this.command = command;
        this.presenter = presenter;
        this.persistencyPort = persistencyPort;
        this.manifestPort = manifestPort;
        this.templatingPort = templatingPort;
        this.gitPort = gitPort;
        this.checkpointResolver = new UpdateCheckpointResolver(gitPort);
    }

    @Override
    public void execute() {
        validateCommand(command);

        BlueprintVersion currentVersion = persistencyPort.findByBlueprintNameAndVersion(command.blueprintName(), command.currentVersionNumber());
        BlueprintVersion nextVersion = persistencyPort.findByBlueprintNameAndVersion(command.blueprintName(), command.nextVersionNumber());

        if (!currentVersion.getBlueprint().getUuid().equals(nextVersion.getBlueprint().getUuid())) {
            throw new BadRequestException(
                    "Current and next blueprint versions must belong to the same blueprint");
        }

        validateNotDocumentationOnly(currentVersion);
        validateNotDocumentationOnly(nextVersion);
        validateParentIsUpdatableBlueprint(nextVersion);

        collectAndThrowIfAnyIssues(manifestPort.collectValidationIssues(currentVersion, nextVersion, command.parameters(), command.targetRepositories()));

        Map<String, JsonNode> nextParentParameters = manifestPort.enrichRequestParametersWithDefaultsIfNeeded(nextVersion.getContent(), command.parameters());

        Map<String, BlueprintVersion> modulesByAlias = retrieveModulesBlueprintVersions(nextVersion);
        validateModulesBlueprintVersions(nextVersion, modulesByAlias);

        collectAndThrowIfAnyIssues(manifestPort.collectProviderMismatchIssues(nextVersion, modulesByAlias));
        collectAndThrowIfAnyIssues(manifestPort.collectModuleParameterResolutionIssues(nextVersion.getContent(), nextParentParameters));

        Map<String, Map<String, JsonNode>> modulesParameters = manifestPort.resolveModuleParameters(nextVersion.getContent(), nextParentParameters);

        Map<String, UpdateDataProductTargetRepositoryDto> targetsByKey = indexTargetRepositoriesByKey(command.targetRepositories());
        List<UpdateRoute> routes = manifestPort.flattenRoutes(nextVersion.getContent());
        Map<String, List<UpdateRoute>> routesByTargetKey = groupRoutesByTargetRepository(routes);
        String rootTargetRepositoryKey = manifestPort.retrieveRootTargetRepositoryKey(nextVersion.getContent());
        List<SourceRepositoryDto> sourceRepositories = sourceRepositoriesForRoutes(nextVersion, modulesByAlias, routes);

        List<UpdateDataProductTargetResult> results = new ArrayList<>();
        gitPort.openSources(nextVersion.getBlueprint(), sourceRepositories, sourcePaths -> {
            UpdateCheckpoints checkpoints = resolveCheckpoints(
                    nextVersion, requireTargetRepository(targetsByKey, rootTargetRepositoryKey));
            for (Map.Entry<String, List<UpdateRoute>> entry : routesByTargetKey.entrySet()) {
                UpdateDataProductTargetRepositoryDto targetRepository = requireTargetRepository(targetsByKey, entry.getKey());
                var result = updateTargetRepository(
                        nextVersion,
                        checkpoints,
                        nextParentParameters,
                        modulesParameters,
                        modulesByAlias,
                        rootTargetRepositoryKey,
                        sourcePaths,
                        targetRepository,
                        entry.getValue());
                results.add(result);
            }
        });

        presenter.presentResult(new UpdateDataProductResult(results, warnings));
    }

    /**
     * Resolves, on the root target repository, the checkpoint every target starts from and the
     * checkpoint tag of this update (first free revision of the next version). Both are shared by all
     * targets, so that the tags of one update have the same name on every repository.
     */
    private UpdateCheckpoints resolveCheckpoints(
            BlueprintVersion nextVersion,
            UpdateDataProductTargetRepositoryDto rootTarget) {
        List<String> checkpointTagNames = gitPort.listTagNames(
                rootTarget.repository(), BlueprintGitNamingConventions.CHECKPOINT_TAG_PREFIX);
        UpdateCheckpointResolver.Resolution resolution = checkpointResolver.resolve(
                command.blueprintName(),
                command.currentVersionNumber(),
                isParametersOnlyUpdate(),
                rootTarget,
                nextVersion.getBlueprint().getBlueprintRepo().getDescriptorTemplatePath(),
                checkpointTagNames);
        warnings.addAll(resolution.warnings());
        // From the root's tags only: a leftover tag on a non-root target (partial failure) makes its push fail.
        String nextCheckpointTag = BlueprintGitNamingConventions.nextFreeCheckpointTag(
                command.nextVersionNumber(), checkpointTagNames);
        return new UpdateCheckpoints(resolution.checkpointTag(), nextCheckpointTag);
    }

    private boolean isParametersOnlyUpdate() {
        return command.currentVersionNumber().equals(command.nextVersionNumber());
    }

    private String parametersChangeTitle(String nextCheckpointTag) {
        return "Change blueprint parameters (blueprint %s@%s, checkpoint %s)"
                .formatted(command.blueprintName(), command.nextVersionNumber(), nextCheckpointTag);
    }

    private Map<String, UpdateDataProductTargetRepositoryDto> indexTargetRepositoriesByKey(
            List<UpdateDataProductTargetRepositoryDto> targetRepositories) {
        Map<String, UpdateDataProductTargetRepositoryDto> targetsByKey = new LinkedHashMap<>();
        for (UpdateDataProductTargetRepositoryDto target : targetRepositories) {
            targetsByKey.put(target.targetId(), target);
        }
        return targetsByKey;
    }

    private Map<String, List<UpdateRoute>> groupRoutesByTargetRepository(List<UpdateRoute> routes) {
        Map<String, List<UpdateRoute>> routesByTargetKey = new LinkedHashMap<>();
        for (UpdateRoute route : routes) {
            routesByTargetKey.computeIfAbsent(route.repositoryKey(), ignored -> new ArrayList<>()).add(route);
        }
        return routesByTargetKey;
    }

    private UpdateDataProductTargetResult updateTargetRepository(
            BlueprintVersion nextVersion,
            UpdateCheckpoints checkpoints,
            Map<String, JsonNode> nextParentParameters,
            Map<String, Map<String, JsonNode>> modulesParameters,
            Map<String, BlueprintVersion> modulesByAlias,
            String rootTargetRepositoryKey,
            Map<String, Path> sourcePaths,
            UpdateDataProductTargetRepositoryDto targetRepository,
            List<UpdateRoute> routes) {
        if (routes.isEmpty()) {
            throw new InternalException(
                    "Update target loop invoked with no routes for key '%s'".formatted(targetRepository.targetId()));
        }

        String targetRepositoryKey = targetRepository.targetId();

        String currentCheckpointTag = checkpoints.current();
        String nextCheckpointTag = checkpoints.next();
        String updateBranchName = BlueprintGitNamingConventions.updateBranchName(nextCheckpointTag);
        String commitMessage = isParametersOnlyUpdate()
                ? parametersChangeTitle(nextCheckpointTag)
                : "Update data product from blueprint %s@%s -> %s".formatted(command.blueprintName(), command.currentVersionNumber(), command.nextVersionNumber());
        AtomicReference<UpdateTargetGitResult> gitResultHolder = new AtomicReference<>();

        gitPort.openTargetAtCheckpoint(
                targetRepository,
                currentCheckpointTag,
                targetPath -> {
                    gitPort.cleanWorkingTreePreservingGit(targetPath);
                    renderRoutedSources(targetRepositoryKey, routes, sourcePaths, targetPath, nextParentParameters, modulesParameters);
                    relocateModuleReferencedFiles(targetPath, routes, sourcePaths, modulesByAlias);
                    renderDescriptorAndLineageOnRootRepository(nextVersion, nextParentParameters, rootTargetRepositoryKey, targetRepositoryKey, sourcePaths, targetPath);

                    if (gitPort.hasWorkingTreeChanges(targetPath)) {
                        var publishResult = publishChangedTarget(targetPath, updateBranchName, nextCheckpointTag, commitMessage);
                        gitResultHolder.set(publishResult);
                    } else {
                        var publishResult = publishUnchangedTarget(targetRepositoryKey, targetPath, nextCheckpointTag);
                        gitResultHolder.set(publishResult);
                    }
                });

        UpdateTargetGitResult updateGitResult = gitResultHolder.get();
        if (updateGitResult == null) {
            throw new InternalException("Update from checkpoint completed without producing a Git result");
        }

        String pullRequestWebUrl = null;
        if (command.createPullRequest() && !updateGitResult.contentUnchanged()) {
            pullRequestWebUrl = tryOpenPullRequest(targetRepository, updateGitResult, currentCheckpointTag, nextCheckpointTag);
        }

        return new UpdateDataProductTargetResult(
                targetRepository.targetId(),
                targetRepository.repository(),
                updateGitResult.updateBranchName(),
                updateGitResult.checkpointTag(),
                updateGitResult.commitHash(),
                pullRequestWebUrl,
                updateGitResult.contentUnchanged());
    }

    private UpdateTargetGitResult publishChangedTarget(
            Path targetPath,
            String updateBranchName,
            String nextCheckpointTag,
            String commitMessage) {
        gitPort.createAndCheckoutBranch(targetPath, updateBranchName);
        String commitHash = gitPort.commitAll(targetPath, updateBranchName, commitMessage, command.commitAuthorName(), command.commitAuthorEmail());
        gitPort.createCheckpointTag(targetPath, nextCheckpointTag, commitHash, command.commitAuthorName(), command.commitAuthorEmail());
        gitPort.pushBranch(targetPath, updateBranchName);
        gitPort.pushTag(targetPath, nextCheckpointTag);
        return new UpdateTargetGitResult(updateBranchName, nextCheckpointTag, commitHash, false);
    }

    private UpdateTargetGitResult publishUnchangedTarget(
            String targetRepositoryKey,
            Path targetPath,
            String nextCheckpointTag) {
        String existingSha = gitPort.resolveCheckedOutCommitSha(targetPath);
        gitPort.createCheckpointTag(targetPath, nextCheckpointTag, existingSha, command.commitAuthorName(), command.commitAuthorEmail());
        gitPort.pushTag(targetPath, nextCheckpointTag);
        warnings.add(buildContentUnchangedWarning(targetRepositoryKey, nextCheckpointTag, existingSha));
        return new UpdateTargetGitResult(null, nextCheckpointTag, existingSha, true);
    }

    private String buildContentUnchangedWarning(
            String targetRepositoryKey,
            String nextCheckpointTag,
            String existingSha) {
        return ("Target repository '%s' content was identical to the current checkpoint; "
                + "checkpoint tag '%s' reuses commit '%s' (no update branch or pull request).")
                .formatted(targetRepositoryKey, nextCheckpointTag, existingSha);
    }

    private UpdateDataProductTargetRepositoryDto requireTargetRepository(
            Map<String, UpdateDataProductTargetRepositoryDto> targetsByKey,
            String targetRepositoryKey) {
        UpdateDataProductTargetRepositoryDto targetRepository = targetsByKey.get(targetRepositoryKey);
        if (targetRepository == null) {
            throw new InternalException(
                    "Missing target repository mapping for key '%s' after validation".formatted(targetRepositoryKey));
        }
        return targetRepository;
    }

    private List<SourceRepositoryDto> sourceRepositoriesForRoutes(
            BlueprintVersion nextVersion,
            Map<String, BlueprintVersion> modulesByAlias,
            List<UpdateRoute> routes) {
        Set<String> requiredSourceIds = routes.stream()
                .map(UpdateRoute::sourceId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return manifestPort.retrieveAllSourceRepositories(nextVersion, nextVersion.getContent(), modulesByAlias)
                .stream()
                .filter(source -> source != null && requiredSourceIds.contains(source.id()))
                .toList();
    }

    private void renderRoutedSources(
            String targetRepositoryKey,
            List<UpdateRoute> routes,
            Map<String, Path> sourcePaths,
            Path targetPath,
            Map<String, JsonNode> nextParentParameters,
            Map<String, Map<String, JsonNode>> modulesParameters) {
        for (UpdateRoute route : routes) {
            Path sourceRoot = sourcePaths.get(route.sourceId());
            if (sourceRoot == null) {
                throw new InternalException(
                        "Source workspace missing for sourceId '%s' when updating repository key '%s'"
                                .formatted(route.sourceId(), targetRepositoryKey));
            }
            Map<String, JsonNode> params = isParentRoute(route)
                    ? nextParentParameters
                    : modulesParameters.getOrDefault(route.sourceId(), Map.of());
            templatingPort.applyRoute(sourceRoot, route.sourcePath(), targetPath, route.destinationPath(), params);
        }
    }

    private void relocateModuleReferencedFiles(
            Path targetPath,
            List<UpdateRoute> routes,
            Map<String, Path> sourcePaths,
            Map<String, BlueprintVersion> modulesByAlias) {
        Set<String> relocatedAliases = new LinkedHashSet<>();
        for (UpdateRoute route : routes) {
            if (isParentRoute(route) || !relocatedAliases.add(route.sourceId())) {
                continue;
            }
            BlueprintVersion moduleVersion = modulesByAlias.get(route.sourceId());
            if (moduleVersion == null) {
                continue;
            }
            List<String> destinationPaths = routes.stream()
                    .filter(candidate -> route.sourceId().equals(candidate.sourceId()))
                    .map(UpdateRoute::destinationPath)
                    .toList();
            templatingPort.relocateModuleReferencedFiles(
                    targetPath,
                    route.sourceId(),
                    moduleVersion,
                    sourcePaths.get(route.sourceId()),
                    destinationPaths);
        }
    }

    private void renderDescriptorAndLineageOnRootRepository(
            BlueprintVersion nextVersion,
            Map<String, JsonNode> nextParentParameters,
            String rootTargetRepositoryKey,
            String targetRepositoryKey,
            Map<String, Path> sourcePaths,
            Path targetPath) {
        BlueprintRepo parentRepo = nextVersion.getBlueprint().getBlueprintRepo();
        if (!targetRepositoryKey.equals(rootTargetRepositoryKey)
                || !StringUtils.hasText(parentRepo.getDescriptorTemplatePath())) {
            return;
        }

        Path parentSourceRoot = sourcePaths.get(PARENT_SOURCE_ID);
        if (parentSourceRoot == null) {
            throw new InternalException(
                    "Parent source workspace missing when rendering descriptor on root key '%s'"
                            .formatted(targetRepositoryKey));
        }
        templatingPort.renderDescriptorToRoot(parentSourceRoot, parentRepo.getDescriptorTemplatePath(), targetPath, nextParentParameters);
        templatingPort.recordParentLineage(targetPath, nextVersion, nextParentParameters);
    }

    private boolean isParentRoute(UpdateRoute route) {
        return PARENT_SOURCE_ID.equals(route.sourceId());
    }

    private Map<String, BlueprintVersion> retrieveModulesBlueprintVersions(BlueprintVersion nextVersion) {
        Map<String, BlueprintVersion> modulesByAlias = new HashMap<>();
        List<UpdateValidationIssue> retrieveIssues = new ArrayList<>();

        for (UpdateCompositionIdentity composition : manifestPort.listCompositionIdentities(nextVersion.getContent())) {
            try {
                modulesByAlias.put(
                        composition.moduleAlias(),
                        persistencyPort.findModuleBlueprintVersion(
                                composition.blueprintName(), composition.blueprintVersion()));
            } catch (NotFoundException e) {
                retrieveIssues.add(new UpdateValidationIssue(
                        composition.fieldPath(),
                        e.getMessage(),
                        "Publish the module version first."));
            }
        }
        collectAndThrowIfAnyIssues(retrieveIssues);
        return modulesByAlias;
    }

    private void validateNotDocumentationOnly(BlueprintVersion version) {
        if (ManifestSpec.isDocumentationOnly(version)) {
            throw new BadRequestException(
                    "Blueprint version %s of %s is documentation only and cannot be used to update a data product"
                            .formatted(version.getVersionNumber(), version.getBlueprint().getName()));
        }
    }

    private void validateParentIsUpdatableBlueprint(BlueprintVersion nextVersion) {
        BlueprintType blueprintType = nextVersion.getBlueprint().getBlueprintType();
        if (blueprintType == BlueprintType.MODULE) {
            throw new BadRequestException(
                    "A Blueprint module cannot be used alone to update a data product. "
                            + "Hint: It can only be used when composed by a Blueprint.");
        }
        BlueprintRepo parentRepo = nextVersion.getBlueprint().getBlueprintRepo();
        if (parentRepo == null) {
            throw new BadRequestException(
                    "Blueprint does not have an associated repository; it cannot be used to update a data product");
        }
        if (!StringUtils.hasText(parentRepo.getDescriptorTemplatePath())) {
            throw new BadRequestException("Descriptor template path is required for a Blueprint");
        }
    }

    private void validateModulesBlueprintVersions(
            BlueprintVersion nextVersion,
            Map<String, BlueprintVersion> modulesByAlias) {
        List<UpdateValidationIssue> validationIssues = new ArrayList<>();

        for (UpdateCompositionIdentity composition : manifestPort.listCompositionIdentities(nextVersion.getContent())) {
            String alias = composition.moduleAlias();
            BlueprintVersion moduleBlueprintVersion = modulesByAlias.get(alias);
            if (moduleBlueprintVersion == null) {
                continue;
            }
            if (ManifestSpec.isDocumentationOnly(moduleBlueprintVersion)) {
                validationIssues.add(new UpdateValidationIssue(
                        composition.fieldPath(),
                        "Composition entry '%s' (%s@%s) references a documentation-only version, which cannot be composed"
                                .formatted(alias, composition.blueprintName(), composition.blueprintVersion()),
                        "Only module versions published from a Git repository may be composed."));
                continue;
            }
            if (!isBlueprintModule(moduleBlueprintVersion)) {
                validationIssues.add(new UpdateValidationIssue(
                        composition.fieldPath(),
                        "Composition entry '%s' (%s@%s) references a Blueprint (root), not a Blueprint module"
                                .formatted(alias, composition.blueprintName(), composition.blueprintVersion()),
                        "Only a Blueprint module may be composed; register and publish the child as blueprintType MODULE."));
            } else if (!manifestPort.isMonorepoNoComposition(moduleBlueprintVersion.getContent())) {
                validationIssues.add(new UpdateValidationIssue(
                        composition.fieldPath(),
                        "Composition module '%s' (%s@%s) is not a monorepo with no composition"
                                .formatted(alias, composition.blueprintName(), composition.blueprintVersion()),
                        "Composition modules must be monorepo with no composition (one repository key, empty composition)."));
            }
            if (isBlueprintModule(moduleBlueprintVersion) && hasDescriptorTemplatePath(moduleBlueprintVersion)) {
                validationIssues.add(new UpdateValidationIssue(
                        composition.fieldPath(),
                        "Composition module '%s' (%s@%s) declares descriptorTemplatePath"
                                .formatted(alias, composition.blueprintName(), composition.blueprintVersion()),
                        "Only the parent (root) blueprint may have descriptorTemplatePath; remove it from the module."));
            }
        }
        collectAndThrowIfAnyIssues(validationIssues);
    }

    private boolean hasDescriptorTemplatePath(BlueprintVersion version) {
        if (version == null || version.getBlueprint() == null || version.getBlueprint().getBlueprintRepo() == null) {
            return false;
        }
        return StringUtils.hasText(version.getBlueprint().getBlueprintRepo().getDescriptorTemplatePath());
    }

    private boolean isBlueprintModule(BlueprintVersion version) {
        return version != null
                && version.getBlueprint() != null
                && version.getBlueprint().getBlueprintType() == BlueprintType.MODULE;
    }

    private void collectAndThrowIfAnyIssues(List<UpdateValidationIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return;
        }
        String message = "Blueprint update validation failed:\n  "
                + issues.stream().map(UpdateValidationIssue::format).collect(Collectors.joining("\n  "));
        throw new BadRequestException(message);
    }

    private String tryOpenPullRequest(
            UpdateDataProductTargetRepositoryDto target,
            UpdateTargetGitResult gitResult,
            String currentTag,
            String nextTag) {
        String prTarget = StringUtils.hasText(target.pullRequestTargetBranch())
                ? target.pullRequestTargetBranch()
                : target.repository().getDefaultBranch();
        String title = isParametersOnlyUpdate()
                ? parametersChangeTitle(nextTag)
                : "Update data product to blueprint %s@%s".formatted(command.blueprintName(), command.nextVersionNumber());
        String body = isParametersOnlyUpdate()
                ? "Automated blueprint parameters change from checkpoint %s to %s.".formatted(currentTag, nextTag)
                : "Automated update from blueprint checkpoint %s to %s.".formatted(currentTag, nextTag);
        try {
            return gitPort.openPullRequest(
                    target.repository(),
                    gitResult.updateBranchName(),
                    prTarget,
                    title,
                    body);
        } catch (GitException e) {
            warnings.add(buildPullRequestWarning(target.repository(), gitResult, e));
            return null;
        }
    }

    private String buildPullRequestWarning(Repository repository, UpdateTargetGitResult gitResult, RuntimeException e) {
        String repoIdentity = StringUtils.hasText(repository.getName())
                ? repository.getName()
                : (StringUtils.hasText(repository.getCloneUrlHttp()) ? repository.getCloneUrlHttp()
                : repository.getId());
        String cause = StringUtils.hasText(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName();
        return ("Pull request creation failed for repository '%s' after update branch '%s' and checkpoint tag '%s' were already pushed: %s")
                .formatted(repoIdentity, gitResult.updateBranchName(), gitResult.checkpointTag(), cause);
    }

    private void validateCommand(UpdateDataProductCommand command) {
        if (command == null) {
            throw new BadRequestException("Update data product command is required");
        }
        if (!StringUtils.hasText(command.blueprintName())) {
            throw new BadRequestException("Blueprint name is required");
        }
        if (!StringUtils.hasText(command.currentVersionNumber())) {
            throw new BadRequestException("Current blueprint version number is required");
        }
        if (!StringUtils.hasText(command.nextVersionNumber())) {
            throw new BadRequestException("Next blueprint version number is required");
        }
        if (command.parameters() == null) {
            throw new BadRequestException("Blueprint parameters are required");
        }
        if (command.targetRepositories() == null || command.targetRepositories().isEmpty()) {
            throw new BadRequestException("At least one target repository is required");
        }
        for (int i = 0; i < command.targetRepositories().size(); i++) {
            UpdateDataProductTargetRepositoryDto target = command.targetRepositories().get(i);
            if (target == null) {
                throw new BadRequestException("Target repository at index %s is required".formatted(i));
            }
            if (!StringUtils.hasText(target.targetId())) {
                throw new BadRequestException("Target repository targetId is required at index %s".formatted(i));
            }
            if (target.repository() == null) {
                throw new BadRequestException("Target repository reference is required at index %s".formatted(i));
            }
        }
    }

    /**
     * Checkpoint tag the targets are opened at, and checkpoint tag created by this update.
     */
    private record UpdateCheckpoints(String current, String next) {
    }
}
