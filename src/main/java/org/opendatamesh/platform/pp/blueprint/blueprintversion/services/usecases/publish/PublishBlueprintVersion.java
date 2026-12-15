package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.publish;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.Blueprint;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.BlueprintType;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.entities.BlueprintVersion;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.entities.BlueprintVersionShort;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.entities.ManifestSpec;
import org.opendatamesh.platform.pp.blueprint.exceptions.BadRequestException;
import org.opendatamesh.platform.pp.blueprint.exceptions.ResourceConflictException;
import org.opendatamesh.platform.pp.blueprint.utils.usecases.TransactionalOutboundPort;
import org.opendatamesh.platform.pp.blueprint.utils.usecases.UseCase;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

class PublishBlueprintVersion implements UseCase {

    private final PublishBlueprintVersionCommand command;
    private final PublishBlueprintVersionPresenter presenter;
    private final PublishBlueprintVersionManifestOutboundPort manifestOutboundPort;
    private final PublishBlueprintVersionPersistenceOutboundPort blueprintVersionPersistencePort;
    private final PublishBlueprintPersistenceOutboundPort blueprintPersistenceOutboundPort;
    private final TransactionalOutboundPort transactionalOutboundPort;

    PublishBlueprintVersion(
            PublishBlueprintVersionCommand command,
            PublishBlueprintVersionPresenter presenter,
            PublishBlueprintVersionManifestOutboundPort manifestOutboundPort,
            PublishBlueprintVersionPersistenceOutboundPort blueprintVersionPersistencePort,
            PublishBlueprintPersistenceOutboundPort blueprintPersistenceOutboundPort,
            TransactionalOutboundPort transactionalOutboundPort) {
        this.command = command;
        this.presenter = presenter;
        this.manifestOutboundPort = manifestOutboundPort;
        this.blueprintVersionPersistencePort = blueprintVersionPersistencePort;
        this.blueprintPersistenceOutboundPort = blueprintPersistenceOutboundPort;
        this.transactionalOutboundPort = transactionalOutboundPort;
    }

    @Override
    public void execute() {
        BlueprintVersion blueprintVersion = command.blueprintVersion();
        blueprintVersion.setUuid(null);

        transactionalOutboundPort.doInTransaction(() -> {

            Blueprint blueprint = blueprintPersistenceOutboundPort.findByUuidOrName(blueprintVersion.getBlueprintUuid(), blueprintVersion.getBlueprint().getName());
            blueprintVersion.setBlueprint(blueprint);

            if (blueprint.getBlueprintRepo() == null) {
                prepareDocumentationOnlyVersion(blueprintVersion);
            } else {
                prepareManifestVersion(blueprint, blueprintVersion);
            }

            Optional<BlueprintVersionShort> existentBlueprintVersion = blueprintVersionPersistencePort.findByBlueprintUuidAndVersionNumber(blueprintVersion.getBlueprintUuid(), blueprintVersion.getVersionNumber());
            if (existentBlueprintVersion.isPresent()) {
                throw new ResourceConflictException("Impossible to publish a Blueprint version already existent");
            }
            BlueprintVersion created = blueprintVersionPersistencePort.createBlueprintVersion(blueprintVersion);
            presenter.presentPublished(created);
        });
    }

    private void prepareManifestVersion(Blueprint blueprint, BlueprintVersion blueprintVersion) {
        if (isEmptyContent(blueprintVersion.getContent())) {
            throw new BadRequestException("This blueprint has a Git repository: versions are published from its manifest");
        }
        validateExistingReadme(blueprint, blueprintVersion);

        JsonNode filled = manifestOutboundPort.autofillManifest(blueprintVersion.getSpec(), blueprintVersion.getSpecVersion(), blueprintVersion.getContent(), blueprint.getName());
        blueprintVersion.setContent(filled);
        manifestOutboundPort.validateManifest(blueprintVersion.getSpec(), blueprintVersion.getSpecVersion(), blueprintVersion.getContent());
        validateModulePublishTopology(blueprint, blueprintVersion);
        validateCompositionModules(blueprintVersion);

        String versionNumber = manifestOutboundPort.extractVersionNumber(blueprintVersion.getContent());
        String specNumber = manifestOutboundPort.extractSpecNumber(blueprintVersion.getContent());
        String specVersion = manifestOutboundPort.extractSpecVersion(blueprintVersion.getContent());

        blueprintVersion.setVersionNumber(versionNumber);
        blueprintVersion.setSpec(specNumber);
        blueprintVersion.setSpecVersion(specVersion);
    }

    /**
     * A blueprint without a repository gets documentation-only versions: no manifest, only the README.
     * The server decides the kind and sets spec, specVersion, tag and content; the client only sends the
     * documentation fields and the version number.
     */
    private void prepareDocumentationOnlyVersion(BlueprintVersion blueprintVersion) {
        if (!StringUtils.hasText(blueprintVersion.getReadme())) {
            throw new BadRequestException(
                    "Readme is required to publish a version of a documentation-only blueprint (without a repository)");
        }
        if (!StringUtils.hasText(blueprintVersion.getVersionNumber())) {
            throw new BadRequestException(
                    "Version number is required to publish a version of a documentation-only blueprint (without a repository)");
        }
        String versionNumber = blueprintVersion.getVersionNumber().trim();
        if (!ManifestSpec.SEMVER.matcher(versionNumber).matches()) {
            throw new BadRequestException(
                    "Version number '%s' is not a valid semantic version. Hint: use MAJOR.MINOR.PATCH, e.g. 1.0.0"
                            .formatted(versionNumber));
        }
        if (!isEmptyContent(blueprintVersion.getContent())) {
            throw new BadRequestException(
                    "Content is not supported for versions of a documentation-only blueprint (without a repository). "
                            + "Hint: omit content or send an empty object.");
        }
        blueprintVersion.setVersionNumber(versionNumber);
        blueprintVersion.setSpec(ManifestSpec.ODM_BLUEPRINT_DOCUMENTATION.getSpec());
        blueprintVersion.setSpecVersion(ManifestSpec.ODM_BLUEPRINT_DOCUMENTATION_SPEC_VERSION);
        blueprintVersion.setTag(null);
        blueprintVersion.setContent(JsonNodeFactory.instance.objectNode());
    }

    private boolean isEmptyContent(JsonNode content) {
        return content == null || content.isNull() || (content.isObject() && content.isEmpty());
    }

    private void validateExistingReadme(Blueprint blueprint, BlueprintVersion blueprintVersion) {
        if (blueprint.getBlueprintRepo() != null && StringUtils.hasText(blueprint.getBlueprintRepo().getReadmePath()) && !StringUtils.hasText(blueprintVersion.getReadme())) {
            throw new BadRequestException("Readme is required to publish a blueprint version if readme path is specified");
        }
    }

    private void validateModulePublishTopology(Blueprint blueprint, BlueprintVersion blueprintVersion) {
        if (blueprint.getBlueprintType() != BlueprintType.MODULE) {
            return;
        }
        if (!manifestOutboundPort.isMonorepoNoComposition(blueprintVersion.getContent())) {
            throw new BadRequestException(
                    "A Blueprint module must be a monorepo with no composition. "
                            + "Hint: Composition modules must be monorepo with no composition "
                            + "(one repository key, empty composition).");
        }
        if (manifestOutboundPort.hasProtectedResources(blueprintVersion.getContent())) {
            throw new BadRequestException(
                    "A Blueprint module must not declare protectedResources. "
                            + "Hint: Remove protectedResources from the module; declare final protected paths on the parent Blueprint.");
        }
        if (manifestOutboundPort.hasRepositoryNamingConventions(blueprintVersion.getContent())) {
            throw new BadRequestException(
                    "A Blueprint module must not declare repository naming conventions. "
                            + "Hint: Remove targetRepositories[].naming from the module; declare naming conventions on the parent Blueprint.");
        }
    }

    private void validateCompositionModules(BlueprintVersion parentVersion) {
        List<String> issues = new ArrayList<>();
        for (PublishCompositionIdentity composition : manifestOutboundPort.listCompositionIdentities(parentVersion.getContent())) {
            BlueprintVersion moduleVersion = blueprintVersionPersistencePort.findModuleBlueprintVersion(composition.blueprintName(), composition.blueprintVersion());
            if (ManifestSpec.isDocumentationOnly(moduleVersion)) {
                issues.add(formatModuleIssue(
                        composition,
                        "Composition entry '%s' (%s@%s) references a documentation-only version, which cannot be composed"
                                .formatted(
                                        composition.moduleAlias(),
                                        composition.blueprintName(),
                                        composition.blueprintVersion()),
                        "Only module versions published from a Git repository may be composed; "
                                + "reference a version published from the module repository."));
                continue;
            }
            if (!isBlueprintModule(moduleVersion)) {
                issues.add(formatModuleIssue(
                        composition,
                        "Composition entry '%s' (%s@%s) references a Blueprint (root), not a Blueprint module"
                                .formatted(
                                        composition.moduleAlias(),
                                        composition.blueprintName(),
                                        composition.blueprintVersion()),
                        "Only a Blueprint module may be composed; register and publish the child as blueprintType MODULE."));
            } else if (!manifestOutboundPort.isMonorepoNoComposition(moduleVersion.getContent())) {
                issues.add(formatModuleIssue(
                        composition,
                        "Composition module '%s' (%s@%s) is not a monorepo with no composition"
                                .formatted(
                                        composition.moduleAlias(),
                                        composition.blueprintName(),
                                        composition.blueprintVersion()),
                        "Composition modules must be monorepo with no composition "
                                + "(one repository key, empty composition)."));
            }
            if (isBlueprintModule(moduleVersion)
                    && manifestOutboundPort.hasProtectedResources(moduleVersion.getContent())) {
                issues.add(formatModuleIssue(
                        composition,
                        "Composition module '%s' (%s@%s) declares protectedResources"
                                .formatted(
                                        composition.moduleAlias(),
                                        composition.blueprintName(),
                                        composition.blueprintVersion()),
                        "Remove protectedResources from the module; declare final protected paths on the parent Blueprint."));
            }
            if (isBlueprintModule(moduleVersion) && hasDescriptorTemplatePath(moduleVersion)) {
                issues.add(formatModuleIssue(
                        composition,
                        "Composition module '%s' (%s@%s) declares descriptorTemplatePath"
                                .formatted(
                                        composition.moduleAlias(),
                                        composition.blueprintName(),
                                        composition.blueprintVersion()),
                        "Only the parent (root) blueprint may have descriptorTemplatePath; remove it from the module."));
            }
            collectMissingModuleParameterMappings(parentVersion, composition, moduleVersion, issues);
        }

        if (!issues.isEmpty()) {
            throw new BadRequestException("Manifest blueprint validation failed:\n  "
                    + String.join("\n  ", issues));
        }
    }

    private void collectMissingModuleParameterMappings(
            BlueprintVersion parentVersion,
            PublishCompositionIdentity composition,
            BlueprintVersion moduleVersion,
            List<String> issues
    ) {
        Set<String> mappedKeys = new HashSet<>(manifestOutboundPort.listMappedChildParameterKeys(
                parentVersion.getContent(), composition.fieldPath()));
        for (String childKey : manifestOutboundPort.listModuleParameterKeysWithoutDefault(moduleVersion.getContent())) {
            if (mappedKeys.contains(childKey)) {
                continue;
            }
            issues.add(formatModuleIssue(
                    composition.fieldPath() + ".parameterMapping." + childKey,
                    "Composition module '%s' (%s@%s) is missing a mapping for parameter '%s' that has no default"
                            .formatted(
                                    composition.moduleAlias(),
                                    composition.blueprintName(),
                                    composition.blueprintVersion(),
                                    childKey),
                    "Add a parameterMapping entry for this child key ({ $param: parentKey } or { value: actualValue }), "
                            + "or declare a default on the module parameter."));
        }
    }

    private String formatModuleIssue(
            PublishCompositionIdentity composition,
            String problem,
            String hint
    ) {
        return formatModuleIssue(composition.fieldPath(), problem, hint);
    }

    private String formatModuleIssue(String fieldPath, String problem, String hint) {
        return "%s: %s. Hint: %s".formatted(fieldPath, problem, hint);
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
}
