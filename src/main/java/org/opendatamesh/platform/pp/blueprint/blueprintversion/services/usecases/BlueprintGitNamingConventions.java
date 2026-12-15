package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases;

import java.util.Collection;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Domain naming and identity policy for Git operations on data-product repositories
 * (checkpoint tags, temporary branches, orphan init branches, default commit author).
 * Distinct from {@code BlueprintVersion.tag} (blueprint source release tag).
 * <p>
 * Checkpoint tags have revisions: the first render of a version is tagged
 * {@code blueprint-v<version>} (revision 1); later renders of the same version
 * (parameter changes, or a retry after an abandoned update) are tagged
 * {@code blueprint-v<version>-r<N>} with {@code N >= 2}.
 */
public final class BlueprintGitNamingConventions {

    public static final String DEFAULT_COMMIT_AUTHOR_NAME = "odm-blueprint-server";
    public static final String DEFAULT_COMMIT_AUTHOR_EMAIL = "odm-blueprint-server@local";
    public static final String CHECKPOINT_TAG_PREFIX = "blueprint-v";

    private static final String REVISION_SEPARATOR = "-r";
    private static final String UPDATE_BRANCH_PREFIX = "update/";

    private BlueprintGitNamingConventions() {
    }

    /**
     * Checkpoint tag of the first render (revision 1) of {@code versionNumber}.
     */
    public static String checkpointTag(String versionNumber) {
        return CHECKPOINT_TAG_PREFIX + versionNumber;
    }

    /**
     * Checkpoint tag of {@code versionNumber} at {@code revision}: no suffix for revision 1,
     * {@code -r<revision>} otherwise.
     */
    public static String checkpointTag(String versionNumber, int revision) {
        if (revision < 1) {
            throw new IllegalArgumentException("Checkpoint revision must be at least 1");
        }
        return revision == 1
                ? checkpointTag(versionNumber)
                : checkpointTag(versionNumber) + REVISION_SEPARATOR + revision;
    }

    /**
     * First checkpoint tag of {@code versionNumber} not present in {@code existingTagNames}:
     * {@code blueprint-v<version>}, then {@code blueprint-v<version>-r2}, {@code -r3}, ...
     */
    public static String nextFreeCheckpointTag(String versionNumber, Collection<String> existingTagNames) {
        int revision = 1;
        while (existingTagNames.contains(checkpointTag(versionNumber, revision))) {
            revision++;
        }
        return checkpointTag(versionNumber, revision);
    }

    /**
     * Revision of {@code tagName} as a checkpoint of {@code versionNumber}: 1 for
     * {@code blueprint-v<version>}, N for {@code blueprint-v<version>-r<N>} (N >= 2),
     * empty for any other tag (other versions, {@code -rc1}, ...).
     */
    public static OptionalInt checkpointRevision(String tagName, String versionNumber) {
        String firstRevisionTag = checkpointTag(versionNumber);
        if (tagName == null || !tagName.startsWith(firstRevisionTag)) {
            return OptionalInt.empty();
        }
        String suffix = tagName.substring(firstRevisionTag.length());
        if (suffix.isEmpty()) {
            return OptionalInt.of(1);
        }
        if (!suffix.startsWith(REVISION_SEPARATOR)) {
            return OptionalInt.empty();
        }
        String digits = suffix.substring(REVISION_SEPARATOR.length());
        if (digits.isEmpty() || digits.length() > 9 || digits.charAt(0) == '0' || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return OptionalInt.empty();
        }
        int revision = Integer.parseInt(digits);
        return revision >= 2 ? OptionalInt.of(revision) : OptionalInt.empty();
    }

    /**
     * Update branch carrying the render tagged {@code checkpointTag}: {@code update/<checkpointTag>}.
     */
    public static String updateBranchName(String checkpointTag) {
        return UPDATE_BRANCH_PREFIX + checkpointTag;
    }

    public static String orphanInitBranchName() {
        return "odm-init/" + UUID.randomUUID();
    }
}
