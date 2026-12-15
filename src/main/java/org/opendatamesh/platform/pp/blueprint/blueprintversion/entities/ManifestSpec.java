package org.opendatamesh.platform.pp.blueprint.blueprintversion.entities;

import java.util.regex.Pattern;

public enum ManifestSpec {
    ODM_BLUEPRINT_MANIFEST("odm-blueprint-manifest"),
    /**
     * Spec set by the server on versions published for a blueprint without a repository
     * (documentation-only versions: README only, empty content, no manifest).
     */
    ODM_BLUEPRINT_DOCUMENTATION("odm-blueprint-documentation");

    public static final String ODM_BLUEPRINT_DOCUMENTATION_SPEC_VERSION = "1.0.0";

    /**
     * Semantic version (MAJOR.MINOR.PATCH with optional pre-release and build), used for manifest
     * {@code version} / {@code specVersion} and for documentation-only version numbers.
     */
    public static final Pattern SEMVER = Pattern.compile(
            "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)"
                    + "(?:-((?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*)(?:\\.(?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?"
                    + "(?:\\+([0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*))?$");

    private final String spec;

    ManifestSpec(String spec) {
        this.spec = spec;
    }

    public String getSpec() {
        return spec;
    }

    public static boolean isDocumentationOnly(BlueprintVersion blueprintVersion) {
        return blueprintVersion != null
                && ODM_BLUEPRINT_DOCUMENTATION.getSpec().equals(blueprintVersion.getSpec());
    }
}
