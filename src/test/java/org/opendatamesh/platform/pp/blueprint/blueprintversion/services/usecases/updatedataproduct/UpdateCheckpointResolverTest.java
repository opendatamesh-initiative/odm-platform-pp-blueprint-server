package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.updatedataproduct;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.opendatamesh.platform.git.model.Repository;
import org.opendatamesh.platform.git.model.RepositoryPointer;
import org.opendatamesh.platform.git.model.RepositoryPointerBranch;
import org.opendatamesh.platform.git.model.RepositoryPointerTag;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintDataProductDescriptorService.UnreadableDescriptorException;
import org.opendatamesh.platform.pp.blueprint.exceptions.BadRequestException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

class UpdateCheckpointResolverTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String BLUEPRINT = "sales";
    private static final String DESCRIPTOR_TEMPLATE = "templates/descriptor.json.vm";
    private static final String VERSION_UUID = "version-uuid-1.2.0";

    /** Descriptor blueprint block per pointer ("branch:main", "tag:blueprint-v1.2.0"). */
    private final Map<String, JsonNode> blueprintByPointer = new HashMap<>();
    private final List<String> readPointers = new ArrayList<>();
    private final Set<String> unparseable = new HashSet<>();
    private UpdateDataProductGitOutboundPort gitPort;
    private UpdateCheckpointResolver resolver;
    private Repository repository;

    @BeforeEach
    void setUp() {
        gitPort = Mockito.mock(UpdateDataProductGitOutboundPort.class);
        doAnswer(invocation -> {
            RepositoryPointer pointer = invocation.getArgument(1);
            String key = pointerKey(pointer);
            readPointers.add(key);
            if (unparseable.contains(key)) {
                throw new UnreadableDescriptorException("templates/descriptor.json", new RuntimeException("bad json"));
            }
            return Optional.ofNullable(blueprintByPointer.get(key));
        }).when(gitPort).readDescriptorBlueprint(any(), any(), eq(DESCRIPTOR_TEMPLATE));
        resolver = new UpdateCheckpointResolver(gitPort);
        repository = new Repository();
        repository.setName("dp-repo");
        repository.setDefaultBranch("main");
    }

    @Test
    void whenHighestRevisionMatchesBranchThenItIsTheCurrentCheckpointWithoutWarnings() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "silver"));
        atTag("blueprint-v1.2.0-r2", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(
                null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0-r2");
        assertThat(resolution.warnings()).isEmpty();
        assertThat(readPointers).containsExactly("branch:main", "tag:blueprint-v1.2.0-r2");
    }

    @Test
    void whenHigherRevisionsAreNotOnBranchThenSkipThemWithWarnings() {
        onBranch("develop", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "silver"));
        atTag("blueprint-v1.2.0-r2", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0-r3", block("1.2.0", "tier", "platinum"));
        atTag("blueprint-v1.2.0-r4", block("1.2.0", "tier", "bronze"));

        UpdateCheckpointResolver.Resolution resolution = resolve(
                "develop",
                List.of("blueprint-v1.2.0-r3", "blueprint-v1.2.0", "blueprint-v1.2.0-r4", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0-r2");
        assertThat(resolution.warnings()).containsExactly(
                "Checkpoint 'blueprint-v1.2.0-r4' is not on 'develop' (update branch 'update/blueprint-v1.2.0-r4' "
                        + "is open or was abandoned); this update starts from 'blueprint-v1.2.0-r2'.",
                "Checkpoint 'blueprint-v1.2.0-r3' is not on 'develop' (update branch 'update/blueprint-v1.2.0-r3' "
                        + "is open or was abandoned); this update starts from 'blueprint-v1.2.0-r2'.");
        assertThat(readPointers).containsExactly(
                "branch:develop", "tag:blueprint-v1.2.0-r4", "tag:blueprint-v1.2.0-r3", "tag:blueprint-v1.2.0-r2");
    }

    @Test
    void whenOnlyFirstRevisionExistsThenItIsTheCurrentCheckpoint() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(null, List.of("blueprint-v1.2.0"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).isEmpty();
    }

    @Test
    void whenNoRevisionMatchesThenFallBackToFirstRevisionWithWarning() {
        onBranch("main", block("1.2.0", "tier", "edited-by-hand"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "silver"));
        atTag("blueprint-v1.2.0-r2", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(
                null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).singleElement().satisfies(warning -> assertThat(warning)
                .contains("matches no checkpoint of blueprint sales@1.2.0")
                .contains("starts from 'blueprint-v1.2.0'"));
    }

    @Test
    void whenNoCheckpointTagExistsThenFallBackToFirstRevisionWithWarning() {
        onBranch("main", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(null, List.of());

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).hasSize(1);
        assertThat(readPointers).containsExactly("branch:main");
    }

    @Test
    void whenTagsOfOtherVersionsOrNotCheckpointsExistThenTheyAreIgnored() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(null, List.of(
                "blueprint-v1.2.0", "blueprint-v1.2.0-rc1", "blueprint-v1.2.00", "blueprint-v1.3.0-r2", "v1.2.0"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).isEmpty();
        assertThat(readPointers).containsExactly("branch:main", "tag:blueprint-v1.2.0");
    }

    @Test
    void whenCandidateDescriptorHasNoBlueprintBlockThenItDoesNotMatch() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(
                null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).singleElement().satisfies(warning -> assertThat(warning)
                .contains("'blueprint-v1.2.0-r2' is not on 'main'"));
    }

    @Test
    void whenCandidateHasSameParametersButAnotherVersionUuidThenItDoesNotMatch() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        ObjectNode republished = block("1.2.0", "tier", "gold");
        republished.put("blueprintVersionUuid", "another-uuid");
        atTag("blueprint-v1.2.0-r2", republished);
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "gold"));

        UpdateCheckpointResolver.Resolution resolution = resolve(
                null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
    }

    @Test
    void whenBranchDescriptorRecordsAnotherVersionThenBadRequest() {
        onBranch("main", block("1.3.0", "tier", "gold"));

        assertThatThrownBy(() -> resolve(null, List.of("blueprint-v1.2.0")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("branch 'main' of repository 'dp-repo' records blueprint sales@1.3.0")
                .hasMessageContaining("starts from sales@1.2.0");
    }

    @Test
    void whenBranchDescriptorRecordsAnotherBlueprintThenBadRequest() {
        ObjectNode other = block("1.2.0", "tier", "gold");
        other.put("blueprintName", "marketing");
        onBranch("main", other);

        assertThatThrownBy(() -> resolve(null, List.of("blueprint-v1.2.0")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("records blueprint marketing@1.2.0");
    }

    @Test
    void whenVersionUpdateAndBranchDescriptorHasNoBlueprintBlockThenFallBackWithWarning() {
        onBranch("main", null);

        UpdateCheckpointResolver.Resolution resolution = resolve(null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).containsExactly(
                "The current checkpoint could not be verified from the data product descriptor (the data product "
                        + "descriptor on 'main' carries no blueprint lineage); this update starts from 'blueprint-v1.2.0'.");
        assertThat(readPointers).containsExactly("branch:main");
    }

    @Test
    void whenParametersOnlyAndBranchDescriptorHasNoBlueprintBlockThenBadRequest() {
        onBranch("main", null);

        assertThatThrownBy(() -> resolve(null, true, DESCRIPTOR_TEMPLATE, List.of("blueprint-v1.2.0")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The parameters of blueprint sales@1.2.0 cannot be changed: the data product descriptor "
                        + "on branch 'main' of repository 'dp-repo' carries no blueprint lineage.");
    }

    @Test
    void whenVersionUpdateAndNoDescriptorTemplateThenFallBackWithWarningWithoutReading() {
        UpdateCheckpointResolver.Resolution resolution =
                resolve(null, false, null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).containsExactly(
                "The current checkpoint could not be verified from the data product descriptor (the blueprint has "
                        + "no descriptor template); this update starts from 'blueprint-v1.2.0'.");
        verifyNoInteractions(gitPort);
    }

    @Test
    void whenParametersOnlyAndNoDescriptorTemplateThenBadRequest() {
        assertThatThrownBy(() -> resolve(null, true, " ", List.of("blueprint-v1.2.0")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("blueprint has no descriptor template");
        verifyNoInteractions(gitPort);
    }

    @Test
    void whenBranchDescriptorCannotBeParsedThenBadRequestNamingBranchAndFile() {
        unparseable.add("branch:main");

        assertThatThrownBy(() -> resolve(null, List.of("blueprint-v1.2.0")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The data product descriptor 'templates/descriptor.json' on branch 'main' of repository "
                        + "'dp-repo' cannot be parsed; fix it and retry.");
    }

    @Test
    void whenCandidateDescriptorCannotBeParsedThenItDoesNotMatch() {
        onBranch("main", block("1.2.0", "tier", "gold"));
        atTag("blueprint-v1.2.0", block("1.2.0", "tier", "gold"));
        unparseable.add("tag:blueprint-v1.2.0-r2");

        UpdateCheckpointResolver.Resolution resolution = resolve(
                null, List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2"));

        assertThat(resolution.checkpointTag()).isEqualTo("blueprint-v1.2.0");
        assertThat(resolution.warnings()).hasSize(1);
    }

    private UpdateCheckpointResolver.Resolution resolve(String branch, List<String> tagNames) {
        return resolve(branch, false, DESCRIPTOR_TEMPLATE, tagNames);
    }

    private UpdateCheckpointResolver.Resolution resolve(
            String branch, boolean parametersOnly, String descriptorTemplate, List<String> tagNames) {
        UpdateDataProductTargetRepositoryDto rootTarget =
                new UpdateDataProductTargetRepositoryDto("root", branch, repository, null);
        return resolver.resolve(BLUEPRINT, "1.2.0", parametersOnly, rootTarget, descriptorTemplate, tagNames);
    }

    private void onBranch(String branch, JsonNode blueprint) {
        blueprintByPointer.put(pointerKey(new RepositoryPointerBranch(branch)), blueprint);
    }

    private void atTag(String tag, JsonNode blueprint) {
        blueprintByPointer.put(pointerKey(new RepositoryPointerTag(tag)), blueprint);
    }

    private static String pointerKey(RepositoryPointer pointer) {
        return (pointer instanceof RepositoryPointerBranch ? "branch:" : "tag:") + pointer.getRefValue();
    }

    private static ObjectNode block(String versionNumber, String parameter, String value) {
        ObjectNode blueprint = MAPPER.createObjectNode();
        blueprint.put("blueprintName", BLUEPRINT);
        blueprint.put("blueprintVersionNumber", versionNumber);
        blueprint.put("blueprintVersionUuid", VERSION_UUID);
        blueprint.putObject("parameters").put(parameter, value);
        return blueprint;
    }
}
