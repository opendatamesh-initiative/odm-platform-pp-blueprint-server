package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.evaluateprotectedresources;

public record ProductRepoRef(
        ProductRepoRefType type,
        String name
) {
    public static ProductRepoRef tag(String name) {
        return new ProductRepoRef(ProductRepoRefType.TAG, name);
    }
}
