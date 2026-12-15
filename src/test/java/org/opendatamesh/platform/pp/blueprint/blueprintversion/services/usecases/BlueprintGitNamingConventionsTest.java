package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

class BlueprintGitNamingConventionsTest {

    @Test
    void whenNoCheckpointOfVersionExistsThenNextFreeIsFirstRevisionWithoutSuffix() {
        assertThat(BlueprintGitNamingConventions.nextFreeCheckpointTag("1.2.0", List.of("blueprint-v1.1.0", "v1.2.0")))
                .isEqualTo("blueprint-v1.2.0");
    }

    @Test
    void whenFirstRevisionExistsThenNextFreeIsR2() {
        assertThat(BlueprintGitNamingConventions.nextFreeCheckpointTag("1.2.0", List.of("blueprint-v1.2.0")))
                .isEqualTo("blueprint-v1.2.0-r2");
    }

    @Test
    void whenRevisionsExistThenNextFreeIsFirstFreeRevision() {
        assertThat(BlueprintGitNamingConventions.nextFreeCheckpointTag(
                "1.2.0", List.of("blueprint-v1.2.0", "blueprint-v1.2.0-r2", "blueprint-v1.2.0-r3")))
                .isEqualTo("blueprint-v1.2.0-r4");
    }

    @Test
    void whenOtherVersionsHaveRevisionsThenTheyAreIgnored() {
        assertThat(BlueprintGitNamingConventions.nextFreeCheckpointTag(
                "1.2.1", List.of("blueprint-v1.2.10", "blueprint-v1.2.1-rc1", "blueprint-v1.2.0-r2")))
                .isEqualTo("blueprint-v1.2.1");
    }

    @Test
    void whenTagIsFirstRevisionThenRevisionIsOne() {
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.0", "1.2.0"))
                .isEqualTo(OptionalInt.of(1));
    }

    @Test
    void whenTagHasRevisionSuffixThenRevisionIsItsNumber() {
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.0-r2", "1.2.0"))
                .isEqualTo(OptionalInt.of(2));
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.0-r12", "1.2.0"))
                .isEqualTo(OptionalInt.of(12));
    }

    @Test
    void whenTagIsNotACheckpointOfTheVersionThenRevisionIsEmpty() {
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.10", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-rc1", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-r1", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-r0", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-r02", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-r", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.1-r2x", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("v1.2.1", "1.2.1")).isEmpty();
        assertThat(BlueprintGitNamingConventions.checkpointRevision("blueprint-v1.2.0", "1.2.1")).isEmpty();
    }

    @Test
    void whenUpdateBranchNameThenPrefixesCheckpointTag() {
        assertThat(BlueprintGitNamingConventions.updateBranchName("blueprint-v1.2.0-r2"))
                .isEqualTo("update/blueprint-v1.2.0-r2");
    }
}
