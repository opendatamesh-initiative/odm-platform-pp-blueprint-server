package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.updatedataproduct;

import com.fasterxml.jackson.databind.JsonNode;
import org.opendatamesh.platform.git.model.Repository;
import org.opendatamesh.platform.git.model.RepositoryPointerBranch;
import org.opendatamesh.platform.git.model.RepositoryPointerTag;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintDataProductDescriptorService.UnreadableDescriptorException;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintGitNamingConventions;
import org.opendatamesh.platform.pp.blueprint.exceptions.BadRequestException;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Finds the checkpoint tag an update starts from: the highest revision of the current version's
 * checkpoint tags ({@code blueprint-v<current>}, {@code -r2}, ...) that reached the integration branch.
 * <p>
 * "Reached" is decided on descriptor content, not on Git ancestry, so that squash, rebase and
 * fast-forward merges are handled the same way: each checkpoint commit holds the descriptor the server
 * rendered, and merging its update branch brings that {@code blueprint} block onto the integration
 * branch unchanged. The first revision, from the highest down, whose block equals the branch's is the
 * current checkpoint; higher revisions are open or abandoned updates and are reported as warnings.
 * When no revision matches (e.g. the block was edited by hand), the first revision is used with a warning.
 * <p>
 * Finding the right checkpoint does not make the PR merge cleanly after a squash or rebase merge: Git still
 * takes the merge base from history, which then predates the checkpoint, so the next PR may conflict (known,
 * accepted limitation; see "Squash and rebase merges of update PRs" in docs/service/blueprint-process.md).
 * <p>
 * Without a descriptor template, or without a {@code blueprint} block on the integration branch (data products
 * instantiated before lineage enrichment), the checkpoint cannot be verified: a version update starts from the
 * first revision with a warning (the behaviour before revisions existed), a parameters-only update is refused.
 * <p>
 * Only the root target repository holds the descriptor; the resolved tag is used on every target,
 * since the tags of one update are created together on all of them.
 */
class UpdateCheckpointResolver {

    static final String BLUEPRINT_NAME_FIELD = "blueprintName";
    static final String BLUEPRINT_VERSION_NUMBER_FIELD = "blueprintVersionNumber";
    static final String BLUEPRINT_VERSION_UUID_FIELD = "blueprintVersionUuid";
    static final String PARAMETERS_FIELD = "parameters";

    record Resolution(String checkpointTag, List<String> warnings) {
    }

    private final UpdateDataProductGitOutboundPort gitPort;

    UpdateCheckpointResolver(UpdateDataProductGitOutboundPort gitPort) {
        this.gitPort = gitPort;
    }

    /**
     * @param blueprintName          blueprint of the update command
     * @param currentVersionNumber   version the data product is rendered from today
     * @param parametersOnly         {@code true} when the update renders the current version again
     * @param rootTarget             root target repository (the one holding the descriptor)
     * @param descriptorTemplatePath descriptor template path of the blueprint repository
     * @param existingTagNames       tag names of the root target repository
     */
    Resolution resolve(
            String blueprintName,
            String currentVersionNumber,
            boolean parametersOnly,
            UpdateDataProductTargetRepositoryDto rootTarget,
            String descriptorTemplatePath,
            Collection<String> existingTagNames) {
        Repository repository = rootTarget.repository();
        String fallback = BlueprintGitNamingConventions.checkpointTag(currentVersionNumber);

        if (!StringUtils.hasText(descriptorTemplatePath)) {
            if (parametersOnly) {
                throw new BadRequestException(
                        ("The parameters of blueprint %s@%s cannot be changed: the blueprint has no descriptor template, "
                                + "so the data product descriptor carries no blueprint lineage.")
                                .formatted(blueprintName, currentVersionNumber));
            }
            return new Resolution(fallback, List.of(unverifiedCheckpointWarning(
                    "the blueprint has no descriptor template", fallback)));
        }

        String integrationBranch = integrationBranch(rootTarget);
        Optional<JsonNode> branchLineage = readBranchLineage(repository, integrationBranch, descriptorTemplatePath);
        if (branchLineage.isEmpty()) {
            if (parametersOnly) {
                throw new BadRequestException(
                        ("The parameters of blueprint %s@%s cannot be changed: the data product descriptor on branch "
                                + "'%s' of repository '%s' carries no blueprint lineage.")
                                .formatted(blueprintName, currentVersionNumber, integrationBranch,
                                        repositoryIdentity(repository)));
            }
            return new Resolution(fallback, List.of(unverifiedCheckpointWarning(
                    "the data product descriptor on '%s' carries no blueprint lineage".formatted(integrationBranch),
                    fallback)));
        }
        JsonNode branchBlueprint = branchLineage.get();
        requireBranchDescriptorOnCurrentVersion(
                branchBlueprint, blueprintName, currentVersionNumber, integrationBranch, repository);

        List<String> candidates = checkpointCandidatesHighestFirst(existingTagNames, currentVersionNumber);
        List<String> skipped = new ArrayList<>();
        for (String candidate : candidates) {
            Optional<JsonNode> candidateBlueprint = readCandidateLineage(repository, candidate, descriptorTemplatePath);
            if (candidateBlueprint.isPresent() && sameRender(candidateBlueprint.get(), branchBlueprint)) {
                List<String> warnings = skipped.stream()
                        .map(skippedTag -> skippedCheckpointWarning(skippedTag, integrationBranch, candidate))
                        .toList();
                return new Resolution(candidate, warnings);
            }
            skipped.add(candidate);
        }

        return new Resolution(fallback, List.of(noMatchingCheckpointWarning(
                integrationBranch, blueprintName, currentVersionNumber, fallback)));
    }

    /**
     * Two renders are the same when they come from the same blueprint version with the same parameters.
     * Nodes are compared as parsed, which assumes the branch and tag descriptors have the same format
     * (JSON vs YAML can parse the same number to different node types).
     */
    static boolean sameRender(JsonNode candidate, JsonNode branch) {
        return Objects.equals(candidate.get(BLUEPRINT_VERSION_UUID_FIELD), branch.get(BLUEPRINT_VERSION_UUID_FIELD))
                && Objects.equals(candidate.get(BLUEPRINT_VERSION_NUMBER_FIELD), branch.get(BLUEPRINT_VERSION_NUMBER_FIELD))
                && Objects.equals(candidate.get(PARAMETERS_FIELD), branch.get(PARAMETERS_FIELD));
    }

    private Optional<JsonNode> readBranchLineage(
            Repository repository, String integrationBranch, String descriptorTemplatePath) {
        try {
            return gitPort.readDescriptorBlueprint(
                    repository, new RepositoryPointerBranch(integrationBranch), descriptorTemplatePath);
        } catch (UnreadableDescriptorException e) {
            throw new BadRequestException(
                    "The data product descriptor '%s' on branch '%s' of repository '%s' cannot be parsed; fix it and retry."
                            .formatted(e.getDescriptorRelativePath(), integrationBranch, repositoryIdentity(repository)),
                    e);
        }
    }

    /**
     * A checkpoint whose descriptor cannot be parsed cannot be the one the branch holds: not a match.
     */
    private Optional<JsonNode> readCandidateLineage(Repository repository, String tag, String descriptorTemplatePath) {
        try {
            return gitPort.readDescriptorBlueprint(repository, new RepositoryPointerTag(tag), descriptorTemplatePath);
        } catch (UnreadableDescriptorException e) {
            return Optional.empty();
        }
    }

    private List<String> checkpointCandidatesHighestFirst(Collection<String> existingTagNames, String versionNumber) {
        return existingTagNames.stream()
                .filter(name -> BlueprintGitNamingConventions.checkpointRevision(name, versionNumber).isPresent())
                .distinct()
                .sorted(Comparator.comparingInt(
                        (String name) -> BlueprintGitNamingConventions.checkpointRevision(name, versionNumber).getAsInt())
                        .reversed())
                .toList();
    }

    private void requireBranchDescriptorOnCurrentVersion(
            JsonNode branchBlueprint,
            String blueprintName,
            String currentVersionNumber,
            String integrationBranch,
            Repository repository) {
        String recordedName = textOrNull(branchBlueprint, BLUEPRINT_NAME_FIELD);
        String recordedVersion = textOrNull(branchBlueprint, BLUEPRINT_VERSION_NUMBER_FIELD);
        if (!blueprintName.equals(recordedName) || !currentVersionNumber.equals(recordedVersion)) {
            throw new BadRequestException(
                    ("The data product descriptor on branch '%s' of repository '%s' records blueprint %s@%s, "
                            + "but the update starts from %s@%s. Reload the data product from that branch and retry.")
                            .formatted(integrationBranch, repositoryIdentity(repository),
                                    recordedName, recordedVersion, blueprintName, currentVersionNumber));
        }
    }

    private String integrationBranch(UpdateDataProductTargetRepositoryDto rootTarget) {
        if (StringUtils.hasText(rootTarget.branch())) {
            return rootTarget.branch();
        }
        String defaultBranch = rootTarget.repository().getDefaultBranch();
        if (!StringUtils.hasText(defaultBranch)) {
            throw new BadRequestException(
                    "Integration branch is required for root target repository '%s' (no branch given and no default branch)"
                            .formatted(rootTarget.targetId()));
        }
        return defaultBranch;
    }

    private String skippedCheckpointWarning(String skippedTag, String integrationBranch, String resolvedTag) {
        return ("Checkpoint '%s' is not on '%s' (update branch '%s' is open or was abandoned); "
                + "this update starts from '%s'.")
                .formatted(skippedTag, integrationBranch,
                        BlueprintGitNamingConventions.updateBranchName(skippedTag), resolvedTag);
    }

    private String unverifiedCheckpointWarning(String reason, String fallbackTag) {
        return "The current checkpoint could not be verified from the data product descriptor (%s); this update starts from '%s'."
                .formatted(reason, fallbackTag);
    }

    private String noMatchingCheckpointWarning(
            String integrationBranch,
            String blueprintName,
            String currentVersionNumber,
            String fallbackTag) {
        return ("The blueprint block of the data product descriptor on '%s' matches no checkpoint of blueprint %s@%s "
                + "(it may have been edited by hand); this update starts from '%s'.")
                .formatted(integrationBranch, blueprintName, currentVersionNumber, fallbackTag);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String repositoryIdentity(Repository repository) {
        if (StringUtils.hasText(repository.getName())) {
            return repository.getName();
        }
        return StringUtils.hasText(repository.getCloneUrlHttp()) ? repository.getCloneUrlHttp() : repository.getId();
    }
}
