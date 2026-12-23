package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.evaluateprotectedresources;

interface EvaluateProtectedResourcesIntegrityGitOutboundPort {

    CloseableWorkingTree cloneDataProductRepository(ProductRepoLocator repo, ProductRepoRef ref);
}
