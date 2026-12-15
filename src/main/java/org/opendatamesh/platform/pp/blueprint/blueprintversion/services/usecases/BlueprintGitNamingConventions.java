package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases;

import java.util.Collection;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
     * Revision of {@code tagName} as a checkpoint of {@code versionNumber}, for example with version {@code 1.2.0}:
     * <ul>
     *   <li>{@code blueprint-v1.2.0} → 1</li>
     *   <li>{@code blueprint-v1.2.0-r3} → 3</li>
     *   <li>{@code blueprint-v1.2.0-r1}, {@code -r01}, {@code -rc1}, {@code blueprint-v1.2.10}, ... → empty
     *       (not a checkpoint of this version)</li>
     * </ul>
     */
    public static OptionalInt checkpointRevision(String tagName, String versionNumber) {
        if (tagName == null) {
            return OptionalInt.empty();
        }
        Matcher matcher = checkpointTagPattern(versionNumber).matcher(tagName);
        if (!matcher.matches()) {
            return OptionalInt.empty();
        }
        String revision = matcher.group(1);
        return OptionalInt.of(revision == null ? 1 : Integer.parseInt(revision));
    }

    /**
     * {@code blueprint-v<version>}, optionally followed by {@code -r<N>}: N from 2 up, no leading zero,
     * at most 9 digits (so it fits an int).
     */
    private static Pattern checkpointTagPattern(String versionNumber) {
        return Pattern.compile(
                Pattern.quote(checkpointTag(versionNumber))
                        + "(?:" + Pattern.quote(REVISION_SEPARATOR) + "([2-9]|[1-9]\\d{1,8}))?");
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
