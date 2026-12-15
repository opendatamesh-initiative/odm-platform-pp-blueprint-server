package org.opendatamesh.platform.pp.blueprint.rest.v2.controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.opendatamesh.platform.git.exceptions.GitClientException;
import org.opendatamesh.platform.git.exceptions.GitOperationException;
import org.opendatamesh.platform.git.exceptions.GitProviderAuthenticationException;
import org.opendatamesh.platform.git.git.GitOperation;
import org.opendatamesh.platform.git.model.*;
import org.opendatamesh.platform.git.provider.GitProvider;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.manifestautofiller.OdmBlueprintManifestAutoFiller;
import org.opendatamesh.platform.pp.blueprint.old.v1.resources.PolicyEvaluationRequestRes;
import org.opendatamesh.platform.pp.blueprint.old.v1.resources.PolicyEvaluationResultRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.BlueprintApplicationIT;
import org.opendatamesh.platform.pp.blueprint.rest.v2.RoutesV2;
import org.opendatamesh.platform.pp.blueprint.rest.v2.mocks.GitProviderFactoryMock;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.ErrorRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint.BlueprintRepoOwnerTypeRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint.BlueprintRepoProviderTypeRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint.BlueprintTypeRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint.BlueprintRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint.usecases.updatedocumentationfields.BlueprintUpdateDocumentationFieldsCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.BlueprintVersionRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.publish.PublishBlueprintVersionCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.publish.PublishBlueprintVersionResponseRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductResultRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductTargetRepositoryRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductTargetResultRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.gitproviders.RepositoryRes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Integration tests for update-data-product endpoint (BDMD-5127).
 */
public class BlueprintUpdateDataProductControllerIT extends BlueprintApplicationIT {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final ObjectMapper YAML_OBJECT_MAPPER = new ObjectMapper(new YAMLFactory());
    private static final List<String> SOURCE_REPO_RESOURCE_FILES = List.of(
            "instantiate/source-repo/README.md",
            "instantiate/source-repo/manifest.yaml",
            "instantiate/source-repo/plain.txt",
            "instantiate/source-repo/templates/config.txt.vm",
            "instantiate/source-repo/templates/descriptor.json.vm",
            "instantiate/source-repo/templates/pipelines/deploy.yaml.vm",
            "instantiate/source-repo/templates/catalog/table.sql.vm",
            "instantiate/source-repo/infrastructure/core/network.tf",
            "instantiate/source-repo/infrastructure/core/iam.tf",
            "instantiate/source-repo/docs/architecture.md",
            "instantiate/source-repo/scripts/bootstrap.sh");

    @Autowired
    private GitProviderFactoryMock gitProviderFactoryMock;

    @BeforeEach
    @AfterEach
    void resetGitMocks() {
        gitProviderFactoryMock.reset();
    }

    /**
     * Scenario: Monorepo without composition updates one target from the current checkpoint
     * Given a published parent with one repository key and no composition
     * And the mapped remote already has checkpoint tag blueprint-v{current}
     * When the client posts update-data-product with that key and next version content
     * Then the server creates update/blueprint-v{next} from the current checkpoint, cleans, applies next root.targets, tags blueprint-v{next}, and returns one result
     */
    @Test
    void whenMonorepoNoCompositionUpdateThenHonorRootTargetsAndCheckpoint(@TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        Files.writeString(targetDir.resolve("from-checkpoint.txt"), "baseline");
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitOperation mockGitOperation = stubUpdateHappyPath(sourceDir, targetDir);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getResults()).hasSize(1);
        assertThat(response.getBody().getResults().getFirst().getUpdateBranchName())
                .isEqualTo("update/blueprint-v2.0.0");
        assertThat(response.getBody().getResults().getFirst().getCheckpointTag()).isEqualTo("blueprint-v2.0.0");
        assertThat(response.getBody().getResults().getFirst().getCommitHash()).isEqualTo("abc123def456");
        assertThat(response.getBody().getResults().getFirst().getPullRequestWebUrl()).isNull();
        assertThat(response.getBody().getResults().getFirst().getContentUnchanged()).isFalse();
        assertThat(response.getBody().getWarnings()).isEmpty();

        ArgumentCaptor<RepositoryPointer> pointerCaptor = ArgumentCaptor.forClass(RepositoryPointer.class);
        verify(mockGitOperation, times(2)).readRepository(any(), pointerCaptor.capture(), any());
        assertThat(pointerCaptor.getAllValues().get(0)).isInstanceOf(RepositoryPointerTag.class);
        assertThat(pointerCaptor.getAllValues().get(0).getRefValue()).isEqualTo("v2.0.0");
        assertThat(pointerCaptor.getAllValues().get(1)).isInstanceOf(RepositoryPointerTag.class);
        assertThat(pointerCaptor.getAllValues().get(1).getRefValue()).isEqualTo("blueprint-v1.0.0");
        verify(mockGitOperation).createAndCheckoutBranch(eq(targetDir.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).pushBranch(eq(targetDir.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).pushTag(eq(targetDir.toFile()), eq("blueprint-v2.0.0"));
        verify(gitProviderFactoryMock.getMockGitProvider(), never()).createPullRequest(any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenUpdateWithPullRequestThenReturnWebUrl(@TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        stubUpdateHappyPath(sourceDir, targetDir);
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        PullRequest pullRequest = new PullRequest();
        pullRequest.setWebUrl("https://github.com/org/dp-repo/pull/42");
        when(mockGitProvider.createPullRequest(any(), any())).thenReturn(pullRequest);

        UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, true, "main");
        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults().getFirst().getPullRequestWebUrl())
                .isEqualTo("https://github.com/org/dp-repo/pull/42");
        assertThat(response.getBody().getWarnings()).isEmpty();

        ArgumentCaptor<CreatePullRequest> prCaptor = ArgumentCaptor.forClass(CreatePullRequest.class);
        verify(mockGitProvider).createPullRequest(any(), prCaptor.capture());
        assertThat(prCaptor.getValue().getSourceBranch()).isEqualTo("update/blueprint-v2.0.0");
        assertThat(prCaptor.getValue().getTargetBranch()).isEqualTo("main");

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenPullRequestTargetBranchOmittedThenUsesRepositoryDefault(@TempDir Path sourceDir, @TempDir Path targetDir)
            throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        stubUpdateHappyPath(sourceDir, targetDir);
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        PullRequest pullRequest = new PullRequest();
        pullRequest.setWebUrl("https://github.com/org/dp-repo/pull/7");
        when(mockGitProvider.createPullRequest(any(), any())).thenReturn(pullRequest);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, true, null), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        ArgumentCaptor<CreatePullRequest> prCaptor = ArgumentCaptor.forClass(CreatePullRequest.class);
        verify(mockGitProvider).createPullRequest(any(), prCaptor.capture());
        assertThat(prCaptor.getValue().getTargetBranch()).isEqualTo("main");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenAuthorOmittedThenUsesServerDefaults(@TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        AtomicReference<Commit> commitRef = new AtomicReference<>();
        stubUpdateHappyPath(sourceDir, targetDir, commitRef);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(commitRef.get().getAuthor()).isEqualTo("odm-blueprint-server");
        assertThat(commitRef.get().getAuthorEmail()).isEqualTo("odm-blueprint-server@local");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Global pull request failure is a warning
     * Given createPullRequest is true and Git push for a target succeeds
     * When opening the PR fails
     * Then HTTP 200 includes that warning and later targets still run
     */
    @Test
    void whenPullRequestOpenFailsThenReturn200WithWarningAndContinueTargets(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir), infraTarget, appTarget);
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        when(mockGitProvider.createPullRequest(any(), any()))
                .thenThrow(new GitClientException(400, "cannot open PR"));

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, true), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(2);
        assertThat(response.getBody().getWarnings()).isNotEmpty();
        assertThat(response.getBody().getWarnings().getFirst()).contains("Pull request creation failed");
        verify(mockGitOperation, times(2)).pushBranch(any(), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation, times(2)).pushTag(any(), eq("blueprint-v2.0.0"));
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenPullRequestFailsAfterSuccessfulUpdateThenReturn200WithWarnings(@TempDir Path sourceDir,
            @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        stubUpdateHappyPath(sourceDir, targetDir);
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        when(mockGitProvider.createPullRequest(any(), any()))
                .thenThrow(new GitClientException(400, "cannot open PR"));

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, true, "main"), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(1);
        assertThat(response.getBody().getResults().getFirst().getUpdateBranchName())
                .isEqualTo("update/blueprint-v2.0.0");
        assertThat(response.getBody().getResults().getFirst().getCheckpointTag()).isEqualTo("blueprint-v2.0.0");
        assertThat(response.getBody().getResults().getFirst().getPullRequestWebUrl()).isNull();
        assertThat(response.getBody().getWarnings()).isNotEmpty();
        assertThat(response.getBody().getWarnings().getFirst()).contains("Pull request creation failed");
        assertThat(response.getBody().getWarnings().getFirst()).contains("already pushed");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenBlueprintNameBlankThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, false, null);
        request.setBlueprintName(" ");

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("BadRequestException");
        assertThat(response.getBody().getMessage()).isEqualTo("Blueprint name is required");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * BDMD-5491 — Update data product refused for a documentation-only blueprint.
     */
    @Test
    void whenUpdateFromDocumentationOnlyBlueprintThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("doc-only-update", "1.0.0", "2.0.0",
                manifestMonorepoNoComposition(), manifestMonorepoNoComposition(), null);
        try {
            UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, false, null);

            ResponseEntity<ErrorRes> response = rest.exchange(
                    apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                    HttpMethod.POST,
                    new HttpEntity<>(request, jsonHeaders()),
                    ErrorRes.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getError()).isEqualTo("BadRequestException");
            assertThat(response.getBody().getMessage()).startsWith("Blueprint does not have an associated repository");
        } finally {
            deleteCreatedBlueprint(context.blueprintUuid);
        }
    }

    /**
     * BDMD-5491 — Repository linked later: the current documentation-only version cannot be updated.
     * Given a documentation-only blueprint with documentation-only version 1.0.0
     * And a repository linked later with a Git version 2.0.0
     * When update-data-product is called from 1.0.0 to 2.0.0
     * Then the response status is 400 and the message states the current version is documentation only
     */
    @Test
    void whenCurrentVersionIsDocumentationOnlyAfterRepositoryLinkedThenReturn400() throws Exception {
        BlueprintRes blueprint = registerBlueprint("doc-only-current", BlueprintTypeRes.BLUEPRINT, null);
        try {
            publishDocumentationOnlyVersion(blueprint.getUuid(), "1.0.0");
            linkRepository(blueprint.getUuid(), blueprint.getName());
            createVersion(blueprint, blueprint.getName(), "2.0.0", manifestMonorepoNoComposition());

            ResponseEntity<ErrorRes> response = rest.exchange(
                    apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                    HttpMethod.POST,
                    new HttpEntity<>(buildUpdateRequest(blueprint.getName(), false, null), jsonHeaders()),
                    ErrorRes.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getError()).isEqualTo("BadRequestException");
            assertThat(response.getBody().getMessage()).isEqualTo(
                    "Blueprint version 1.0.0 of " + blueprint.getName()
                            + " is documentation only and cannot be used to update a data product");
        } finally {
            deleteCreatedBlueprint(blueprint.getUuid());
        }
    }

    /**
     * BDMD-5491 — The next version cannot be documentation only.
     * Given a blueprint whose version 1.0.0 comes from a manifest and whose version 2.0.0 is documentation only
     * When update-data-product is called from 1.0.0 to 2.0.0
     * Then the response status is 400 and the message states the next version is documentation only
     */
    @Test
    void whenNextVersionIsDocumentationOnlyThenReturn400() throws Exception {
        BlueprintRes blueprint = registerBlueprint("doc-only-next", BlueprintTypeRes.BLUEPRINT, buildBlueprintRepo());
        try {
            createVersion(blueprint, blueprint.getName(), "1.0.0", manifestMonorepoNoComposition());
            createDocumentationOnlyVersion(blueprint, "2.0.0");

            ResponseEntity<ErrorRes> response = rest.exchange(
                    apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                    HttpMethod.POST,
                    new HttpEntity<>(buildUpdateRequest(blueprint.getName(), false, null), jsonHeaders()),
                    ErrorRes.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getMessage()).isEqualTo(
                    "Blueprint version 2.0.0 of " + blueprint.getName()
                            + " is documentation only and cannot be used to update a data product");
        } finally {
            deleteCreatedBlueprint(blueprint.getUuid());
        }
    }

    /**
     * BDMD-5491 — A documentation-only module version cannot be composed.
     * Given a next parent composing a documentation-only module version
     * When update-data-product is called
     * Then validation fails before Git with a message naming the documentation-only version
     */
    @Test
    void whenCompositionChildIsDocumentationOnlyVersionThenReturn400() throws Exception {
        BlueprintRes moduleBlueprint = registerBlueprint("doc-only-module", BlueprintTypeRes.MODULE, null);
        ModuleBlueprint storage = new ModuleBlueprint(moduleBlueprint.getUuid(), moduleBlueprint.getName(), "3.0.1");
        publishDocumentationOnlyVersion(moduleBlueprint.getUuid(), "3.0.1");
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode manifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(manifest, storage, serving);
        BlueprintPair context = createBlueprintWithVersions("full-stack-dp", "1.0.0", "2.0.0", manifest, manifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);
        try {
            ResponseEntity<ErrorRes> response = rest.exchange(
                    apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                    HttpMethod.POST,
                    new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                    ErrorRes.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getMessage()).contains("references a documentation-only version");
            assertThat(response.getBody().getMessage()).doesNotContain("not a monorepo with no composition");
            verify(mockGitOperation, never()).readRepository(any(), any(), any());
        } finally {
            deleteCreatedBlueprint(context.blueprintUuid);
            deleteCreatedBlueprint(storage.blueprintUuid());
            deleteCreatedBlueprint(serving.blueprintUuid());
        }
    }

    @Test
    void whenCurrentAndNextEqualThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, false, null);
        request.setNextVersionNumber("1.0.0");

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("BadRequestException");
        assertThat(response.getBody().getMessage())
                .isEqualTo("Current and next blueprint version numbers must be different");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenTargetRepositoriesEmptyThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, false, null);
        request.setTargetRepositories(List.of());

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo("At least one target repository is required");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenDuplicateTargetIdThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        UpdateDataProductCommandRes request = buildUpdateRequest(context.blueprintName, false, null);
        UpdateDataProductTargetRepositoryRes second = new UpdateDataProductTargetRepositoryRes();
        second.setTargetId(OdmBlueprintManifestAutoFiller.DEFAULT_REPOSITORY_KEY);
        second.setRepository(buildTargetRepository());
        request.setTargetRepositories(List.of(request.getTargetRepositories().getFirst(), second));

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage())
                .contains("Duplicate targetId")
                .contains("Send each targetId once");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenUnknownBlueprintThenReturn404() {
        UpdateDataProductCommandRes request = buildUpdateRequest("does-not-exist", false, null);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(request, jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().getError()).isEqualTo("NotFoundException");
        assertThat(response.getBody().getMessage()).contains("does-not-exist");
    }

    /**
     * Scenario: Missing current checkpoint is not treated as unchanged
     * Given a mapped remote lacks blueprint-v{current}
     * When update-data-product reaches that target
     * Then the operation fails at open-target without classifying the remote as contentUnchanged
     */
    @Test
    void whenCurrentCheckpointMissingThenFailWithoutContentUnchanged(@TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);
        doThrow(new GitOperationException("readRepository", "checkpoint tag blueprint-v1.0.0 was not found"))
                .when(mockGitOperation).readRepository(any(), any(), any());

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("GitOperationFailed");
        assertThat(response.getBody().getMessage()).contains("blueprint-v1.0.0");
        verify(mockGitOperation, never()).isWorkingTreeClean(any());
        verify(mockGitOperation, never()).createAndCheckoutBranch(any(), anyString());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenUpdateBranchAlreadyExistsThenReturn400(@TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        Files.writeString(targetDir.resolve("from-checkpoint.txt"), "baseline");
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitOperation mockGitOperation = stubUpdateHappyPath(sourceDir, targetDir);
        doThrow(new GitOperationException("createAndCheckoutBranch", "branch update/blueprint-v2.0.0 already exists"))
                .when(mockGitOperation).createAndCheckoutBranch(any(), anyString());

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("GitOperationFailed");
        assertThat(response.getBody().getMessage()).contains("update/blueprint-v2.0.0");
        verify(mockGitOperation, never()).pushTag(any(), anyString());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    @Test
    void whenGitCredentialsInvalidThenReturn400() throws Exception {
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        when(mockGitProvider.gitOperation())
                .thenThrow(new GitProviderAuthenticationException("Authentication failed for Git provider"));

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("Git Provider Authentication Failed");
        assertThat(response.getBody().getMessage()).doesNotContain("test-token");
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Next version with extra or renamed repository key is rejected
     * Given current and next parent versions of the same blueprint
     * When next targetRepositories[] keys differ from current
     * Then the API returns 400 listing the structural delta with a hint to keep keys stable or instantiate new remotes
     * And no Git mutation occurs
     */
    @Test
    void whenNextRepositoryKeysDifferThenReturn400WithoutGit() throws Exception {
        JsonNode currentManifest = manifestMonorepoNoComposition();
        ObjectNode nextManifest = (ObjectNode) currentManifest.deepCopy();
        ArrayNode repositories = (ArrayNode) nextManifest.get("targetRepositories");
        ObjectNode extra = repositories.addObject();
        extra.put("key", "extra");
        extra.put("description", "extra repository");

        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("Repository keys differ");
        assertThat(response.getBody().getMessage()).contains("content-only");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Monorepo with composition updates one target from parent and modules
     * Given a next parent composing published 1→1 modules into one key at non-nested paths
     * And the remote has blueprint-v{current}
     * When update-data-product runs with next parameterMapping
     * Then parent and module routes are re-rendered into that one remote and lineage is parent-only
     */
    @Test
    void whenMonorepoWithCompositionUpdateThenRenderParentAndModulesIntoOneTarget(
            @TempDir Path sourceDir,
            @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        writeSafeDescriptor(sourceDir);

        ModuleBlueprint storage = createPublishedModule("odm-blueprint-s3-lake", "3.0.1");
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode manifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(manifest, storage, serving);

        BlueprintPair context = createBlueprintWithVersions("full-stack-dp", "1.0.0", "2.0.0", manifest, manifest);
        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir, sourceDir, sourceDir), targetDir);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(1);
        assertThat(Files.isDirectory(targetDir.resolve("core"))).isTrue();
        assertThat(Files.isDirectory(targetDir.resolve("data-plane/storage"))).isTrue();
        assertThat(Files.isDirectory(targetDir.resolve("app/serving"))).isTrue();
        assertThat(Files.isDirectory(targetDir.resolve(".odm/blueprint"))).isTrue();
        assertThat(Files.exists(targetDir.resolve(".odm/storage/README.md"))).isTrue();
        assertThat(Files.exists(targetDir.resolve(".odm/serving/README.md"))).isTrue();
        assertThat(Files.exists(targetDir.resolve("data-plane/storage/README.md"))).isFalse();
        verify(mockGitOperation, times(4)).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(storage.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /**
     * Scenario: Polyrepo without composition updates each remote independently
     * Given a next parent with two or more keys and no composition
     * And each mapped remote has blueprint-v{current}
     * When update-data-product supplies a complete targetId map
     * Then each remote gets its own update branch and next checkpoint tag of the same name
     * And lineage and descriptor exist only on the target marked isRoot true
     */
    @Test
    void whenPolyrepoNoCompositionUpdateThenFanOutResultsAndRootLineageOnly(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir), infraTarget, appTarget);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, false), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(2);
        assertThat(response.getBody().getResults())
                .extracting(UpdateDataProductTargetResultRes::getCheckpointTag)
                .containsOnly("blueprint-v2.0.0");
        assertThat(Files.exists(appTarget.resolve(".odm/blueprint/blueprint-manifest.yaml"))).isTrue();
        assertThat(Files.exists(infraTarget.resolve(".odm/blueprint"))).isFalse();
        assertThat(Files.exists(infraTarget.resolve("terraform"))).isTrue();
        verify(mockGitOperation, times(2)).pushBranch(any(), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation, times(2)).pushTag(any(), eq("blueprint-v2.0.0"));
        // One shared parent source clone plus one clone for each target checkpoint.
        verify(mockGitOperation, times(3)).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Polyrepo with composition routes parent and modules across remotes
     * Given next composition targets pointing at different declared keys
     * When update-data-product runs
     * Then each key that receives routes is updated from its own current checkpoint
     * And module Git provider type and base URL match the parent
     */
    @Test
    void whenPolyrepoWithCompositionUpdateThenRouteModulesAndMatchGitProvider(
            @TempDir Path sourceDir,
            @TempDir Path pipelineTarget,
            @TempDir Path apiTarget) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        writePolyrepoSourceFiles(sourceDir);
        writeSafeDescriptor(sourceDir);

        ModuleBlueprint ingest = createPublishedModule("odm-blueprint-ingest-batch", "2.0.0");
        ModuleBlueprint consume = createPublishedModule("odm-blueprint-consumer-api", "1.1.0");
        ObjectNode manifest = (ObjectNode) manifestPolyrepoWithComposition();
        rewritePolyrepoCompositionRefs(manifest, ingest, consume);

        BlueprintPair context = createBlueprintWithVersions("mesh-polyrepo", "1.0.0", "2.0.0", manifest, manifest);
        GitOperation mockGitOperation = stubUpdateHappyPath(
                List.of(sourceDir, sourceDir, sourceDir), pipelineTarget, apiTarget);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoCompositionUpdateRequest(context.blueprintName), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(2);
        verify(mockGitOperation, times(2)).pushTag(any(), eq("blueprint-v2.0.0"));
        // Parent and two modules are cloned once, then both targets are cloned.
        verify(mockGitOperation, times(5)).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(ingest.blueprintUuid());
        deleteCreatedBlueprint(consume.blueprintUuid());
    }

    /**
     * Scenario: Composition module that is not monorepo-no-composition is rejected
     * Given a next parent composing a published polyrepo module
     * When update-data-product is called
     * Then validation fails before Git with a monorepo-no-composition hint
     */
    @Test
    void whenCompositionModuleIsNotMonorepoNoCompositionThenReturn400() throws Exception {
        ModuleBlueprint storage = createPublishedModule(
                "odm-blueprint-s3-lake",
                "3.0.1",
                manifestPolyrepoNoComposition(),
                buildModuleBlueprintRepo());
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode manifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(manifest, storage, serving);

        BlueprintPair context = createBlueprintWithVersions("full-stack-dp", "1.0.0", "2.0.0", manifest, manifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("not a monorepo with no composition");
        assertThat(response.getBody().getMessage()).contains("monorepo with no composition");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(storage.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /**
     * Scenario: Composition child that is a catalog Blueprint is rejected
     * Given a next parent composing a published Blueprint (root), not a MODULE
     * When update-data-product is called
     * Then validation fails before Git with a hint that only a Blueprint module may be composed
     */
    @Test
    void whenCompositionChildIsCatalogBlueprintThenReturn400() throws Exception {
        ModuleBlueprint composedBlueprint = createPublishedCatalogBlueprint(
                "odm-blueprint-s3-lake",
                "3.0.1",
                manifestMonorepoNoComposition());
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode manifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(manifest, composedBlueprint, serving);

        BlueprintPair context = createBlueprintWithVersions("full-stack-dp", "1.0.0", "2.0.0", manifest, manifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("not a Blueprint module");
        assertThat(response.getBody().getMessage()).contains("Only a Blueprint module may be composed");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(composedBlueprint.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /*
     * Feature: Composition and instantiate by blueprintType
     * Scenario: Updating a data product from a Blueprint module alone returns 400
     *   Given a published MODULE with two versions
     *   When the client calls update-data-product with that MODULE as the parent
     *   Then the response status is 400
     *   And the message states that a Blueprint module cannot be used alone to update a data product
     */
    @Test
    void whenUpdateDataProductFromBlueprintModuleThenReturn400() throws Exception {
        ModuleBlueprint module = createPublishedModule("module-alone-update", "1.0.0");
        publishModuleVersion(module, "2.0.0");

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(module.blueprintName(), false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("cannot be used alone to update a data product");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());

        deleteCreatedBlueprint(module.blueprintUuid());
    }

    /**
     * Scenario: Composition module Git provider mismatch is rejected
     * Given a next parent and a module whose provider type or base URL differs
     * When update-data-product is called
     * Then validation fails before Git with a provider mismatch hint
     */
    @Test
    void whenCompositionModuleProviderMismatchesParentThenReturn400() throws Exception {
        BlueprintRes.BlueprintRepoRes gitlabRepo = buildModuleBlueprintRepo();
        gitlabRepo.setProviderType(BlueprintRepoProviderTypeRes.GITLAB);
        gitlabRepo.setProviderBaseUrl("https://gitlab.com");
        gitlabRepo.setRemoteUrlHttp("https://gitlab.com/org/module-repo.git");
        gitlabRepo.setRemoteUrlSsh("git@gitlab.com:org/module-repo.git");

        ModuleBlueprint storage = createPublishedModule(
                "odm-blueprint-s3-lake", "3.0.1", manifestMonorepoNoComposition(), gitlabRepo);
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode manifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(manifest, storage, serving);

        BlueprintPair context = createBlueprintWithVersions("full-stack-dp", "1.0.0", "2.0.0", manifest, manifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("Git provider type or base URL does not match");
        assertThat(response.getBody().getMessage()).contains("same Git provider type and base URL");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(storage.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /**
     * Scenario: Root key or topology change is rejected
     * Given current 1→1 and next N→1 or a different isRoot targetRepositories[] key
     * When update-data-product is called
     * Then validation fails with a structure-change hint before Git
     */
    @Test
    void whenRootKeyOrTopologyDiffersThenReturn400() throws Exception {
        JsonNode currentManifest = manifestMonorepoNoComposition();
        ObjectNode nextManifest = (ObjectNode) manifestMonorepoWithComposition();

        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("content-only");
        assertThat(response.getBody().getMessage()).containsAnyOf("topology", "Repository keys");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Route or composition slot change is rejected
     * Given next root.targets or composition alias/blueprintName/targets differ from current
     * When update-data-product is called
     * Then 400 collect-all includes those layout mismatches
     */
    @Test
    void whenRoutesOrCompositionSlotsDifferThenReturn400() throws Exception {
        JsonNode currentManifest = manifestMonorepoNoComposition();
        ObjectNode nextManifest = (ObjectNode) currentManifest.deepCopy();
        ObjectNode rootTarget = (ObjectNode) nextManifest.at("/instantiation/0/targets/0");
        rootTarget.put("destinationPath", "renamed/");

        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("Root target routes differ");
        assertThat(response.getBody().getMessage()).contains("content-only");
        verify(mockGitOperation, never()).readRepository(any(), any(), any());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: parameterMapping change is applied from next
     * Given the same composition slot and keys
     * And next parameterMapping rewires $param or value entries
     * When update-data-product runs
     * Then module files render with the next mapping and the request succeeds
     */
    @Test
    void whenNextParameterMappingDiffersThenUpdateSucceeds(
            @TempDir Path sourceDir,
            @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        writeSafeDescriptor(sourceDir);

        ModuleBlueprint storage = createPublishedModule("odm-blueprint-s3-lake", "3.0.1");
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");
        ObjectNode currentManifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(currentManifest, storage, serving);
        ObjectNode nextManifest = currentManifest.deepCopy();
        ObjectNode storageMapping = (ObjectNode) nextManifest.at("/composition/0/parameterMapping");
        storageMapping.putObject("region").put("$param", "projectSlug");

        BlueprintPair context = createBlueprintWithVersions(
                "full-stack-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);
        stubUpdateHappyPath(List.of(sourceDir, sourceDir, sourceDir), targetDir);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(1);

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(storage.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /**
     * Scenario: Same-slot module blueprintVersion bump is allowed
     * Given composition alias and blueprintName and targets unchanged
     * And blueprintVersion points at a newer published 1→1 module
     * When update-data-product runs
     * Then the newer module sources are materialized at their release tag
     */
    @Test
    void whenSameSlotModuleVersionBumpsThenUpdateUsesNextModuleTag(
            @TempDir Path sourceDir,
            @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        writeSafeDescriptor(sourceDir);

        ModuleBlueprint storage = createPublishedModule("odm-blueprint-s3-lake", "3.0.1");
        publishModuleVersion(storage, "3.0.2");
        ModuleBlueprint serving = createPublishedModule("odm-blueprint-api-skeleton", "1.4.0");

        ObjectNode currentManifest = (ObjectNode) manifestMonorepoWithComposition();
        rewriteCompositionRefs(currentManifest, storage, serving);
        ObjectNode nextManifest = currentManifest.deepCopy();
        ((ObjectNode) nextManifest.at("/composition/0")).put("blueprintVersion", "3.0.2");
        rewriteCompositionRefs(nextManifest, storage.withVersion("3.0.2"), serving);

        BlueprintPair context = createBlueprintWithVersions(
                "full-stack-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir, sourceDir, sourceDir), targetDir);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildCompositionUpdateRequest(context.blueprintName, false), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        ArgumentCaptor<RepositoryPointer> pointerCaptor = ArgumentCaptor.forClass(RepositoryPointer.class);
        verify(mockGitOperation, atLeastOnce()).readRepository(any(), pointerCaptor.capture(), any());
        assertThat(pointerCaptor.getAllValues().stream().map(RepositoryPointer::getRefValue))
                .contains("v3.0.2");

        deleteCreatedBlueprint(context.blueprintUuid);
        deleteCreatedBlueprint(storage.blueprintUuid());
        deleteCreatedBlueprint(serving.blueprintUuid());
    }

    /**
     * Scenario: Next structural problems are all reported with hints
     * Given a next manifest missing root.repository, with empty root.targets, unused keys, and overlapping destinations
     * When update-data-product is called
     * Then the 400 body lists every problem and a hint for each
     * And Git is not invoked
     */
    @Test
    void whenNextManifestHasMultipleStructuralProblemsThenListAllWithHints() throws Exception {
        JsonNode currentManifest = manifestMonorepoNoComposition();
        JsonNode nextManifest = readYamlManifestResource("manifest/invalid/multiple-structural-errors.yaml");

        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0", currentManifest, nextManifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, false, null), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        String message = response.getBody().getMessage();
        assertThat(message).contains("Blueprint update validation failed");
        assertThat(message).contains("Hint:");
        assertThat(message.split("\n").length).isGreaterThanOrEqualTo(3);
        verify(mockGitOperation, never()).readRepository(any(), any(), any());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Git failure stops later targets
     * Given two polyrepo remotes
     * When the first target Git operation fails after a valid request
     * Then later targets are not processed and the request fails
     */
    @Test
    void whenFirstTargetGitFailsThenDoNotProcessLaterTargets(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);
        when(mockGitProvider.getRepository(anyString(), anyString())).thenReturn(Optional.of(new Repository()));

        AtomicInteger targetIndex = new AtomicInteger(0);
        AtomicInteger sourceIndex = new AtomicInteger(0);
        doAnswer(invocation -> {
            RepositoryPointer pointer = invocation.getArgument(1);
            Consumer<File> consumer = invocation.getArgument(2);
            String ref = pointer.getRefValue();
            if (ref.startsWith("blueprint-v")) {
                sourceIndex.set(0);
                if (targetIndex.getAndIncrement() == 0) {
                    throw new GitOperationException("readRepository", "simulated git failure on first target");
                }
                consumer.accept(appTarget.toFile());
            } else {
                consumer.accept(sourceDir.toFile());
                sourceIndex.incrementAndGet();
            }
            return null;
        }).when(mockGitOperation).readRepository(any(), any(), any());

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, false), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(mockGitOperation, times(2)).readRepository(any(), any(), any());
        verify(mockGitOperation, never()).pushBranch(any(), anyString());
        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Polyrepo update succeeds when a secondary remote has no content delta
     * Given a next parent with two or more repository keys
     * And each mapped remote has checkpoint blueprint-v{current}
     * And after clean and next render one secondary remote working tree is clean and the root remote has changes
     * When update-data-product runs
     * Then the request returns HTTP 200
     * And the dirty remote gets an update branch, next checkpoint tag on a new commit, and optional PR when requested
     * And the clean remote gets blueprint-v{next} on the existing checkpoint SHA with no commit, no branch push, and no PR
     * And results include contentUnchanged true for the clean remote and a warning naming that target
     */
    @Test
    void whenPolyrepoSecondaryRemoteUnchangedThenRetagOnlyAndContinueDirtyTargets(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        writeSafeDescriptor(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir), infraTarget, appTarget);
        when(mockGitOperation.isWorkingTreeClean(infraTarget.toFile())).thenReturn(true);
        when(mockGitOperation.isWorkingTreeClean(appTarget.toFile())).thenReturn(false);
        when(mockGitOperation.getCheckedOutCommitSha(infraTarget.toFile())).thenReturn("unchanged-infra-sha");
        when(mockGitOperation.getHeadSha(eq(appTarget.toFile()), anyString())).thenReturn("dirty-app-sha");

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        PullRequest pullRequest = new PullRequest();
        pullRequest.setWebUrl("https://github.com/org/app-repo/pull/9");
        when(mockGitProvider.createPullRequest(any(), any())).thenReturn(pullRequest);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, true), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(2);

        UpdateDataProductTargetResultRes infraResult = response.getBody().getResults().stream()
                .filter(r -> "infra-repo".equals(r.getTargetId()))
                .findFirst()
                .orElseThrow();
        UpdateDataProductTargetResultRes appResult = response.getBody().getResults().stream()
                .filter(r -> "app-repo".equals(r.getTargetId()))
                .findFirst()
                .orElseThrow();

        assertThat(infraResult.getContentUnchanged()).isTrue();
        assertThat(infraResult.getUpdateBranchName()).isNull();
        assertThat(infraResult.getPullRequestWebUrl()).isNull();
        assertThat(infraResult.getCheckpointTag()).isEqualTo("blueprint-v2.0.0");
        assertThat(infraResult.getCommitHash()).isEqualTo("unchanged-infra-sha");

        assertThat(appResult.getContentUnchanged()).isFalse();
        assertThat(appResult.getUpdateBranchName()).isEqualTo("update/blueprint-v2.0.0");
        assertThat(appResult.getCommitHash()).isEqualTo("dirty-app-sha");
        assertThat(appResult.getPullRequestWebUrl()).isEqualTo("https://github.com/org/app-repo/pull/9");

        assertThat(response.getBody().getWarnings()).anySatisfy(w -> assertThat(w).contains("infra-repo"));

        verify(mockGitOperation, never()).commit(eq(infraTarget.toFile()), any());
        verify(mockGitOperation, never()).createAndCheckoutBranch(eq(infraTarget.toFile()), anyString());
        verify(mockGitOperation, never()).pushBranch(eq(infraTarget.toFile()), anyString());
        verify(mockGitOperation).pushTag(eq(infraTarget.toFile()), eq("blueprint-v2.0.0"));
        verify(mockGitOperation).createAndCheckoutBranch(eq(appTarget.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).pushBranch(eq(appTarget.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).pushTag(eq(appTarget.toFile()), eq("blueprint-v2.0.0"));
        verify(mockGitProvider, times(1)).createPullRequest(any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Single-target identical render is a successful no-op
     * Given a monorepo no-composition target whose next pure render matches the current checkpoint
     * When update-data-product runs
     * Then HTTP 200 is returned with one result row contentUnchanged true
     * And blueprint-v{next} is pushed on the existing SHA
     * And commit, pushBranch, and openPullRequest are not invoked
     */
    @Test
    void whenMonorepoNextRenderMatchesCheckpointThenRetagWithoutCommitOrBranch(
            @TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitOperation mockGitOperation = stubUpdateHappyPath(sourceDir, targetDir);
        when(mockGitOperation.isWorkingTreeClean(any())).thenReturn(true);
        when(mockGitOperation.getCheckedOutCommitSha(any())).thenReturn("same-as-current-sha");

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, true, "main"), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(1);
        UpdateDataProductTargetResultRes result = response.getBody().getResults().getFirst();
        assertThat(result.getContentUnchanged()).isTrue();
        assertThat(result.getUpdateBranchName()).isNull();
        assertThat(result.getPullRequestWebUrl()).isNull();
        assertThat(result.getCheckpointTag()).isEqualTo("blueprint-v2.0.0");
        assertThat(result.getCommitHash()).isEqualTo("same-as-current-sha");
        assertThat(response.getBody().getWarnings()).anySatisfy(w ->
                assertThat(w).contains(OdmBlueprintManifestAutoFiller.DEFAULT_REPOSITORY_KEY));

        verify(mockGitOperation, never()).commit(any(), any());
        verify(mockGitOperation, never()).createAndCheckoutBranch(any(), anyString());
        verify(mockGitOperation, never()).pushBranch(any(), anyString());
        verify(mockGitOperation).pushTag(eq(targetDir.toFile()), eq("blueprint-v2.0.0"));
        verify(gitProviderFactoryMock.getMockGitProvider(), never()).createPullRequest(any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Feature: Update checkpoint isolation
     *
     * Scenario: Reused unchanged checkpoint does not bypass publication integrity
     *   Given a Blueprint update reuses an unchanged pure-render checkpoint
     *   And the product snapshot being published contains tampering under a protected path
     *   When protected-resources integrity is evaluated
     *   Then evaluationResult is false
     *   And the comparison uses the published product ref rather than treating checkpoint reuse as approval
     */
    @Test
    void whenUnchangedCheckpointIsReusedThenTamperedPublicationStillFailsIntegrity(
            @TempDir Path sourceDir, @TempDir Path targetDir, @TempDir Path publishedProduct) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitOperation mockGitOperation = stubUpdateHappyPath(sourceDir, targetDir);
        when(mockGitOperation.isWorkingTreeClean(any())).thenReturn(true);
        when(mockGitOperation.getCheckedOutCommitSha(any())).thenReturn("same-as-current-sha");

        ResponseEntity<UpdateDataProductResultRes> updateResponse = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, true, "main"), jsonHeaders()),
                UpdateDataProductResultRes.class);
        assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updateResponse.getBody().getResults().getFirst().getContentUnchanged()).isTrue();
        assertThat(updateResponse.getBody().getResults().getFirst().getCheckpointTag()).isEqualTo("blueprint-v2.0.0");

        gitProviderFactoryMock.reset();
        Files.createDirectories(publishedProduct.resolve("infrastructure/core"));
        Files.copy(
                sourceDir.resolve("infrastructure/core/network.tf"),
                publishedProduct.resolve("infrastructure/core/network.tf"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.copy(
                sourceDir.resolve("infrastructure/core/iam.tf"),
                publishedProduct.resolve("infrastructure/core/iam.tf"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.createDirectories(publishedProduct.resolve("docs"));
        Files.copy(
                sourceDir.resolve("docs/architecture.md"),
                publishedProduct.resolve("docs/architecture.md"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(publishedProduct.resolve("infrastructure/core/network.tf"), "tampered after checkpoint reuse\n");

        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation evaluateGit = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(evaluateGit);
        when(mockGitProvider.getRepository(anyString(), anyString())).thenReturn(Optional.of(new Repository()));
        doAnswer(invocation -> {
            Repository repository = invocation.getArgument(0);
            Consumer<File> consumer = invocation.getArgument(2);
            String cloneUrl = repository.getCloneUrlHttp();
            if (cloneUrl != null && cloneUrl.contains("customer360")) {
                consumer.accept(publishedProduct.toFile());
            } else {
                consumer.accept(sourceDir.toFile());
            }
            return null;
        }).when(evaluateGit).readRepository(any(), any(), any());
        doNothing().when(evaluateGit).createAndCheckoutOrphanBranch(any(), anyString());
        doNothing().when(evaluateGit).addAll(any());
        doNothing().when(evaluateGit).commit(any(), any(Commit.class));
        when(evaluateGit.getHeadSha(any(), anyString())).thenReturn("deadbeefcafebabe");
        doNothing().when(evaluateGit).addTag(any(), any(Tag.class));

        ObjectNode event = OBJECT_MAPPER.createObjectNode();
        ObjectNode version = event.putObject("eventContent").putObject("dataProductVersion");
        version.put("tag", "publication-v1");
        ObjectNode content = version.putObject("content");
        ObjectNode blueprint = content.putObject("blueprint");
        blueprint.put("blueprintName", context.blueprintName());
        blueprint.put("blueprintVersionNumber", "2.0.0");
        ObjectNode parameters = blueprint.putObject("parameters");
        parameters.put("environment", "prod");
        parameters.put("retentionDays", 365);
        ObjectNode dataProduct = version.putObject("dataProduct");
        ObjectNode repo = dataProduct.putObject("dataProductRepo");
        repo.put("remoteUrlHttp", "https://github.com/org/customer360.git");
        repo.put("providerType", "GITHUB");
        repo.put("providerBaseUrl", "https://github.com");

        PolicyEvaluationRequestRes evaluateRequest = new PolicyEvaluationRequestRes();
        evaluateRequest.setPolicyEvaluationId(7L);
        evaluateRequest.setObjectToEvaluate(event);
        ResponseEntity<PolicyEvaluationResultRes> evaluateResponse = rest.exchange(
                apiUrlFromString("/api/v1/up/validator/evaluate-policy"),
                HttpMethod.POST,
                new HttpEntity<>(evaluateRequest, jsonHeaders()),
                PolicyEvaluationResultRes.class);

        assertThat(evaluateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(evaluateResponse.getBody().getEvaluationResult()).isFalse();
        assertThat(evaluateResponse.getBody().getOutputObject().getMessage()).contains("network.tf");
        ArgumentCaptor<RepositoryPointer> pointerCaptor = ArgumentCaptor.forClass(RepositoryPointer.class);
        verify(evaluateGit, atLeastOnce()).readRepository(any(), pointerCaptor.capture(), any());
        assertThat(pointerCaptor.getAllValues())
                .anyMatch(pointer -> pointer instanceof RepositoryPointerTag
                        && "publication-v1".equals(pointer.getRefValue()));
        assertThat(pointerCaptor.getAllValues())
                .noneMatch(pointer -> pointer.getRefValue() != null && pointer.getRefValue().startsWith("blueprint-v"));

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: All targets unchanged still succeed
     * Given every mapped remote has an identical next render
     * When update-data-product runs
     * Then HTTP 200 returns a results row per key all contentUnchanged true
     * And each remote receives only the next checkpoint tag push
     */
    @Test
    void whenAllTargetsUnchangedThenReturn200WithContentUnchangedResults(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir), infraTarget, appTarget);
        when(mockGitOperation.isWorkingTreeClean(any())).thenReturn(true);
        when(mockGitOperation.getCheckedOutCommitSha(any())).thenReturn("shared-unchanged-sha");

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, true), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getResults()).hasSize(2);
        assertThat(response.getBody().getResults())
                .allSatisfy(r -> {
                    assertThat(r.getContentUnchanged()).isTrue();
                    assertThat(r.getUpdateBranchName()).isNull();
                    assertThat(r.getPullRequestWebUrl()).isNull();
                    assertThat(r.getCheckpointTag()).isEqualTo("blueprint-v2.0.0");
                    assertThat(r.getCommitHash()).isEqualTo("shared-unchanged-sha");
                });
        assertThat(response.getBody().getWarnings()).hasSize(2);

        verify(mockGitOperation, never()).commit(any(), any());
        verify(mockGitOperation, never()).createAndCheckoutBranch(any(), anyString());
        verify(mockGitOperation, never()).pushBranch(any(), anyString());
        verify(mockGitOperation, times(2)).pushTag(any(), eq("blueprint-v2.0.0"));
        verify(gitProviderFactoryMock.getMockGitProvider(), never()).createPullRequest(any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Dirty remote still commits and can open a pull request
     * Given a target whose next render differs from the current checkpoint
     * And createPullRequest is true
     * When update-data-product runs
     * Then the server creates the update branch, commits, tags the new SHA, pushes branch and tag, and opens a PR
     */
    @Test
    void whenTargetHasContentDeltaThenCommitTagPushAndOptionalPullRequest(
            @TempDir Path sourceDir, @TempDir Path targetDir) throws Exception {
        writeSourceBlueprintFiles(sourceDir);
        BlueprintPair context = createBlueprintWithVersions("mesh-dp", "1.0.0", "2.0.0");
        GitOperation mockGitOperation = stubUpdateHappyPath(sourceDir, targetDir);
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        PullRequest pullRequest = new PullRequest();
        pullRequest.setWebUrl("https://github.com/org/dp-repo/pull/55");
        when(mockGitProvider.createPullRequest(any(), any())).thenReturn(pullRequest);

        ResponseEntity<UpdateDataProductResultRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildUpdateRequest(context.blueprintName, true, "main"), jsonHeaders()),
                UpdateDataProductResultRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        UpdateDataProductTargetResultRes result = response.getBody().getResults().getFirst();
        assertThat(result.getContentUnchanged()).isFalse();
        assertThat(result.getUpdateBranchName()).isEqualTo("update/blueprint-v2.0.0");
        assertThat(result.getCommitHash()).isEqualTo("abc123def456");
        assertThat(result.getPullRequestWebUrl()).isEqualTo("https://github.com/org/dp-repo/pull/55");

        verify(mockGitOperation).createAndCheckoutBranch(eq(targetDir.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).commit(eq(targetDir.toFile()), any());
        verify(mockGitOperation).pushBranch(eq(targetDir.toFile()), eq("update/blueprint-v2.0.0"));
        verify(mockGitOperation).pushTag(eq(targetDir.toFile()), eq("blueprint-v2.0.0"));
        verify(mockGitProvider).createPullRequest(any(), any());

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    /**
     * Scenario: Next checkpoint tag collision on an unchanged remote still fails
     * Given a clean working tree after render
     * And blueprint-v{next} already exists on that remote
     * When the no-op path tries to create the next tag
     * Then the request fails with a Git error and later targets are not processed
     */
    @Test
    void whenUnchangedRemoteNextTagAlreadyExistsThenFailFast(
            @TempDir Path sourceDir,
            @TempDir Path infraTarget,
            @TempDir Path appTarget) throws Exception {
        writePolyrepoSourceFiles(sourceDir);
        JsonNode manifest = manifestPolyrepoNoComposition();
        BlueprintPair context = createBlueprintWithVersions("split-stack", "1.0.0", "2.0.0", manifest, manifest);

        GitOperation mockGitOperation = stubUpdateHappyPath(List.of(sourceDir), infraTarget, appTarget);
        when(mockGitOperation.isWorkingTreeClean(any())).thenReturn(true);
        when(mockGitOperation.getCheckedOutCommitSha(any())).thenReturn("unchanged-sha");
        doThrow(new GitOperationException("addTag", "tag blueprint-v2.0.0 already exists"))
                .when(mockGitOperation).addTag(eq(infraTarget.toFile()), any(Tag.class));

        ResponseEntity<ErrorRes> response = rest.exchange(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_UPDATE_DATA_PRODUCT),
                HttpMethod.POST,
                new HttpEntity<>(buildPolyrepoUpdateRequest(context.blueprintName, false), jsonHeaders()),
                ErrorRes.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError()).isEqualTo("GitOperationFailed");
        assertThat(response.getBody().getMessage()).contains("blueprint-v2.0.0");
        verify(mockGitOperation, never()).pushTag(any(), anyString());
        verify(mockGitOperation, never()).createAndCheckoutBranch(eq(appTarget.toFile()), anyString());
        verify(mockGitOperation, never()).addTag(eq(appTarget.toFile()), any(Tag.class));

        deleteCreatedBlueprint(context.blueprintUuid);
    }

    private GitOperation stubUpdateHappyPath(Path sourceDir, Path targetDir) {
        return stubUpdateHappyPath(List.of(sourceDir), targetDir);
    }

    private GitOperation stubUpdateHappyPath(Path sourceDir, Path targetDir, AtomicReference<Commit> commitRef) {
        return stubUpdateHappyPath(List.of(sourceDir), commitRef, targetDir);
    }

    private GitOperation stubUpdateHappyPath(List<Path> sourceDirsInCloneOrder, Path... targetDirs) {
        return stubUpdateHappyPath(sourceDirsInCloneOrder, null, targetDirs);
    }

    private GitOperation stubUpdateHappyPath(
            List<Path> sourceDirsInCloneOrder,
            AtomicReference<Commit> commitRef,
            Path... targetDirs) {
        GitProvider mockGitProvider = gitProviderFactoryMock.getMockGitProvider();
        GitOperation mockGitOperation = Mockito.mock(GitOperation.class);
        when(mockGitProvider.gitOperation()).thenReturn(mockGitOperation);
        when(mockGitProvider.getRepository(anyString(), anyString())).thenReturn(Optional.of(new Repository()));

        AtomicInteger targetIndex = new AtomicInteger(0);
        AtomicInteger sourceIndex = new AtomicInteger(0);
        doAnswer(invocation -> {
            RepositoryPointer pointer = invocation.getArgument(1);
            Consumer<File> consumer = invocation.getArgument(2);
            String ref = pointer.getRefValue();
            if (ref.startsWith("blueprint-v")) {
                sourceIndex.set(0);
                int idx = Math.min(targetIndex.getAndIncrement(), targetDirs.length - 1);
                consumer.accept(targetDirs[idx].toFile());
            } else {
                int idx = Math.min(sourceIndex.getAndIncrement(), sourceDirsInCloneOrder.size() - 1);
                consumer.accept(sourceDirsInCloneOrder.get(idx).toFile());
            }
            return null;
        }).when(mockGitOperation).readRepository(any(), any(), any());

        when(mockGitOperation.createAndCheckoutBranch(any(), anyString())).thenReturn("abc123def456");
        when(mockGitOperation.isWorkingTreeClean(any())).thenReturn(false);
        when(mockGitOperation.getCheckedOutCommitSha(any())).thenReturn("abc123def456");
        doNothing().when(mockGitOperation).addAll(any());
        doAnswer(invocation -> {
            if (commitRef != null) {
                commitRef.set(invocation.getArgument(1));
            }
            return null;
        }).when(mockGitOperation).commit(any(), any());
        when(mockGitOperation.getHeadSha(any(), anyString())).thenReturn("abc123def456");
        doNothing().when(mockGitOperation).addTag(any(), any(Tag.class));
        doNothing().when(mockGitOperation).pushBranch(any(), anyString());
        doNothing().when(mockGitOperation).pushTag(any(), anyString());
        return mockGitOperation;
    }

    private UpdateDataProductCommandRes buildUpdateRequest(
            String blueprintName,
            boolean createPullRequest,
            String pullRequestTargetBranch) {
        UpdateDataProductCommandRes request = new UpdateDataProductCommandRes();
        request.setBlueprintName(blueprintName);
        request.setCurrentVersionNumber("1.0.0");
        request.setNextVersionNumber("2.0.0");
        request.setCreatePullRequest(createPullRequest);

        UpdateDataProductTargetRepositoryRes target = new UpdateDataProductTargetRepositoryRes();
        target.setTargetId(OdmBlueprintManifestAutoFiller.DEFAULT_REPOSITORY_KEY);
        target.setRepository(buildTargetRepository());
        target.setPullRequestTargetBranch(pullRequestTargetBranch);
        request.setTargetRepositories(List.of(target));

        Map<String, JsonNode> parameters = new LinkedHashMap<>();
        parameters.put("environment", OBJECT_MAPPER.valueToTree("prod"));
        parameters.put("retentionDays", OBJECT_MAPPER.valueToTree(365));
        request.setParameters(parameters);
        return request;
    }

    private RepositoryRes buildTargetRepository() {
        return buildTargetRepository("dp-repo", "dp-repo");
    }

    private RepositoryRes buildTargetRepository(String id, String name) {
        RepositoryRes repositoryRes = new RepositoryRes();
        repositoryRes.setId(id);
        repositoryRes.setName(name);
        repositoryRes.setDescription(name);
        repositoryRes.setCloneUrlHttp("https://github.com/org/" + name + ".git");
        repositoryRes.setCloneUrlSsh("git@github.com:org/" + name + ".git");
        repositoryRes.setDefaultBranch("main");
        repositoryRes.setOwnerId("org");
        return repositoryRes;
    }

    private UpdateDataProductCommandRes buildCompositionUpdateRequest(String blueprintName, boolean createPullRequest) {
        UpdateDataProductCommandRes request = new UpdateDataProductCommandRes();
        request.setBlueprintName(blueprintName);
        request.setCurrentVersionNumber("1.0.0");
        request.setNextVersionNumber("2.0.0");
        request.setCreatePullRequest(createPullRequest);

        UpdateDataProductTargetRepositoryRes target = new UpdateDataProductTargetRepositoryRes();
        target.setTargetId(OdmBlueprintManifestAutoFiller.DEFAULT_REPOSITORY_KEY);
        target.setRepository(buildTargetRepository());
        request.setTargetRepositories(List.of(target));

        Map<String, JsonNode> parameters = new LinkedHashMap<>();
        parameters.put("projectSlug", OBJECT_MAPPER.valueToTree("acme-lake"));
        parameters.put("enablePiiMasking", OBJECT_MAPPER.valueToTree(true));
        request.setParameters(parameters);
        return request;
    }

    private UpdateDataProductCommandRes buildPolyrepoUpdateRequest(String blueprintName, boolean createPullRequest) {
        UpdateDataProductCommandRes request = new UpdateDataProductCommandRes();
        request.setBlueprintName(blueprintName);
        request.setCurrentVersionNumber("1.0.0");
        request.setNextVersionNumber("2.0.0");
        request.setCreatePullRequest(createPullRequest);

        UpdateDataProductTargetRepositoryRes infra = new UpdateDataProductTargetRepositoryRes();
        infra.setTargetId("infra-repo");
        infra.setRepository(buildTargetRepository("infra-repository-id", "infra-repo"));
        UpdateDataProductTargetRepositoryRes app = new UpdateDataProductTargetRepositoryRes();
        app.setTargetId("app-repo");
        app.setRepository(buildTargetRepository("app-repository-id", "app-repo"));
        request.setTargetRepositories(List.of(infra, app));
        request.setParameters(Map.of("awsRegion", OBJECT_MAPPER.valueToTree("eu-west-1")));
        return request;
    }

    private UpdateDataProductCommandRes buildPolyrepoCompositionUpdateRequest(String blueprintName) {
        UpdateDataProductCommandRes request = new UpdateDataProductCommandRes();
        request.setBlueprintName(blueprintName);
        request.setCurrentVersionNumber("1.0.0");
        request.setNextVersionNumber("2.0.0");
        request.setCreatePullRequest(false);

        UpdateDataProductTargetRepositoryRes pipeline = new UpdateDataProductTargetRepositoryRes();
        pipeline.setTargetId("pipeline-repo");
        pipeline.setRepository(buildTargetRepository("pipeline-repository-id", "pipeline-repo"));
        UpdateDataProductTargetRepositoryRes api = new UpdateDataProductTargetRepositoryRes();
        api.setTargetId("api-repo");
        api.setRepository(buildTargetRepository("api-repository-id", "api-repo"));
        request.setTargetRepositories(List.of(pipeline, api));
        request.setParameters(Map.of("dataDomain", OBJECT_MAPPER.valueToTree("customer360")));
        return request;
    }

    private ModuleBlueprint createPublishedModule(String blueprintName, String version) throws Exception {
        return createPublishedModule(blueprintName, version, manifestMonorepoNoComposition(), buildModuleBlueprintRepo());
    }

    private ModuleBlueprint createPublishedCatalogBlueprint(
            String blueprintName,
            String version,
            JsonNode manifestContent) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String uniqueBlueprintName = blueprintName + "-" + suffix;
        BlueprintRes blueprint = new BlueprintRes();
        blueprint.setName(uniqueBlueprintName);
        blueprint.setDisplayName(uniqueBlueprintName + "-display");
        blueprint.setDescription(uniqueBlueprintName + "-description");
        blueprint.setBlueprintType(BlueprintTypeRes.BLUEPRINT);
        blueprint.setBlueprintRepo(buildBlueprintRepo());

        ResponseEntity<BlueprintRes> createdBlueprint = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINTS),
                new HttpEntity<>(blueprint),
                BlueprintRes.class);
        assertThat(createdBlueprint.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdBlueprint.getBody()).isNotNull();

        createVersion(createdBlueprint.getBody(), uniqueBlueprintName, version, manifestContent);
        return new ModuleBlueprint(createdBlueprint.getBody().getUuid(), uniqueBlueprintName, version);
    }

    private ModuleBlueprint createPublishedModule(
            String blueprintName,
            String version,
            JsonNode manifestContent,
            BlueprintRes.BlueprintRepoRes blueprintRepo) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String uniqueBlueprintName = blueprintName + "-" + suffix;
        BlueprintRes blueprint = new BlueprintRes();
        blueprint.setName(uniqueBlueprintName);
        blueprint.setDisplayName(uniqueBlueprintName + "-display");
        blueprint.setDescription(uniqueBlueprintName + "-description");
        blueprint.setBlueprintType(BlueprintTypeRes.MODULE);
        blueprint.setBlueprintRepo(blueprintRepo);

        ResponseEntity<BlueprintRes> createdBlueprint = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINTS),
                new HttpEntity<>(blueprint),
                BlueprintRes.class);
        assertThat(createdBlueprint.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdBlueprint.getBody()).isNotNull();

        createVersion(createdBlueprint.getBody(), uniqueBlueprintName, version, manifestContent);
        return new ModuleBlueprint(createdBlueprint.getBody().getUuid(), uniqueBlueprintName, version);
    }

    private void publishModuleVersion(ModuleBlueprint module, String version) throws Exception {
        BlueprintRes blueprint = new BlueprintRes();
        blueprint.setUuid(module.blueprintUuid());
        blueprint.setName(module.blueprintName());
        createVersion(blueprint, module.blueprintName(), version, manifestMonorepoNoComposition());
    }

    private void rewriteCompositionRefs(ObjectNode parentManifest, ModuleBlueprint storage, ModuleBlueprint serving) {
        for (JsonNode node : parentManifest.get("composition")) {
            ObjectNode composition = (ObjectNode) node;
            if ("storage".equals(composition.get("module").asText())) {
                composition.put("blueprintName", storage.blueprintName());
                composition.put("blueprintVersion", storage.versionNumber());
            } else if ("serving".equals(composition.get("module").asText())) {
                composition.put("blueprintName", serving.blueprintName());
                composition.put("blueprintVersion", serving.versionNumber());
            }
        }
    }

    private void rewritePolyrepoCompositionRefs(ObjectNode parentManifest, ModuleBlueprint ingest, ModuleBlueprint consume) {
        for (JsonNode node : parentManifest.get("composition")) {
            ObjectNode composition = (ObjectNode) node;
            if ("ingest".equals(composition.get("module").asText())) {
                composition.put("blueprintName", ingest.blueprintName());
                composition.put("blueprintVersion", ingest.versionNumber());
            } else if ("consume".equals(composition.get("module").asText())) {
                composition.put("blueprintName", consume.blueprintName());
                composition.put("blueprintVersion", consume.versionNumber());
            }
        }
    }

    private void writeSafeDescriptor(Path sourceDir) throws IOException {
        Path descriptor = sourceDir.resolve("templates/descriptor.json.vm");
        Files.createDirectories(descriptor.getParent());
        Files.writeString(descriptor, """
                {
                  "dataProductDescriptor": "1.0.0",
                  "info": {
                    "name": "composed-product"
                  }
                }
                """);
    }

    private void writePolyrepoSourceFiles(Path sourceDir) throws IOException {
        Files.createDirectories(sourceDir.resolve("terraform"));
        Files.writeString(sourceDir.resolve("terraform/main.tf"), "resource \"null\" \"x\" {}");
        Files.createDirectories(sourceDir.resolve("policies"));
        Files.writeString(sourceDir.resolve("policies/policy.rego"), "package policy");
        Files.createDirectories(sourceDir.resolve("application/templates"));
        Files.writeString(sourceDir.resolve("application/README.md"), "# app");
        Files.writeString(sourceDir.resolve("application/manifest.yaml"), "spec: odm-blueprint-manifest\n");
        Files.createDirectories(sourceDir.resolve("core/templates"));
        Files.writeString(sourceDir.resolve("core/templates/descriptor.json.vm"), """
                {
                  "dataProductDescriptor": "1.0.0",
                  "info": {
                    "name": "polyrepo-composition"
                  }
                }
                """);
        Files.createDirectories(sourceDir.resolve("templates"));
        Files.writeString(sourceDir.resolve("templates/descriptor.json.vm"), """
                {
                  "dataProductDescriptor": "1.0.0",
                  "info": {
                    "name": "polyrepo-product"
                  }
                }
                """);
    }

    private JsonNode manifestMonorepoWithComposition() throws Exception {
        return readYamlManifestResource("manifest/example-2.2-monorepo-composition.yaml");
    }

    private JsonNode manifestPolyrepoNoComposition() throws Exception {
        return readYamlManifestResource("manifest/example-2.3-polyrepo-no-composition.yaml");
    }

    private JsonNode manifestPolyrepoWithComposition() throws Exception {
        return readYamlManifestResource("manifest/example-2.4-polyrepo-composition.yaml");
    }

    private JsonNode readYamlManifestResource(String resourcePath) throws IOException {
        try (InputStream inputStream = Thread.currentThread().getContextClassLoader().getResourceAsStream(resourcePath)) {
            return YAML_OBJECT_MAPPER.readTree(inputStream);
        }
    }

    private BlueprintPair createBlueprintWithVersions(String blueprintName, String currentVersion, String nextVersion)
            throws Exception {
        return createBlueprintWithVersions(
                blueprintName, currentVersion, nextVersion,
                manifestMonorepoNoComposition(), manifestMonorepoNoComposition());
    }

    private BlueprintPair createBlueprintWithVersions(
            String blueprintName,
            String currentVersion,
            String nextVersion,
            JsonNode currentManifest,
            JsonNode nextManifest) throws Exception {
        return createBlueprintWithVersions(blueprintName, currentVersion, nextVersion,
                currentManifest, nextManifest, buildBlueprintRepo());
    }

    private BlueprintPair createBlueprintWithVersions(
            String blueprintName,
            String currentVersion,
            String nextVersion,
            JsonNode currentManifest,
            JsonNode nextManifest,
            BlueprintRes.BlueprintRepoRes blueprintRepo) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String uniqueBlueprintName = blueprintName + "-" + suffix;

        BlueprintRes blueprint = new BlueprintRes();
        blueprint.setName(uniqueBlueprintName);
        blueprint.setDisplayName(uniqueBlueprintName + "-display");
        blueprint.setDescription(uniqueBlueprintName + "-description");
        blueprint.setBlueprintType(BlueprintTypeRes.BLUEPRINT);
        blueprint.setBlueprintRepo(blueprintRepo);

        ResponseEntity<BlueprintRes> createdBlueprint = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINTS),
                new HttpEntity<>(blueprint),
                BlueprintRes.class);
        assertThat(createdBlueprint.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdBlueprint.getBody()).isNotNull();

        createVersion(createdBlueprint.getBody(), uniqueBlueprintName, currentVersion, currentManifest);
        createVersion(createdBlueprint.getBody(), uniqueBlueprintName, nextVersion, nextManifest);
        return new BlueprintPair(createdBlueprint.getBody().getUuid(), uniqueBlueprintName);
    }

    private void createVersion(BlueprintRes blueprint, String blueprintName, String version, JsonNode manifestContent) {
        ObjectNode content = (ObjectNode) manifestContent.deepCopy();
        content.put("name", blueprintName);
        content.put("version", version);

        BlueprintVersionRes versionRes = new BlueprintVersionRes();
        versionRes.setName(blueprintName + "-" + version);
        versionRes.setDescription("version " + version);
        versionRes.setReadme("README.md");
        versionRes.setTag("v" + version);
        versionRes.setVersionNumber(version);
        versionRes.setSpec("odm-blueprint-manifest");
        versionRes.setSpecVersion("1.0.0");
        versionRes.setBlueprint(blueprint);
        versionRes.setContent(content);

        ResponseEntity<BlueprintVersionRes> createdVersion = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS),
                new HttpEntity<>(versionRes),
                BlueprintVersionRes.class);
        assertThat(createdVersion.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private BlueprintRes registerBlueprint(String blueprintName, BlueprintTypeRes blueprintType,
                                          BlueprintRes.BlueprintRepoRes blueprintRepo) {
        String uniqueBlueprintName = blueprintName + "-" + UUID.randomUUID().toString().substring(0, 8);
        BlueprintRes blueprint = new BlueprintRes();
        blueprint.setName(uniqueBlueprintName);
        blueprint.setDisplayName(uniqueBlueprintName + "-display");
        blueprint.setDescription(uniqueBlueprintName + "-description");
        blueprint.setBlueprintType(blueprintType);
        blueprint.setBlueprintRepo(blueprintRepo);
        ResponseEntity<BlueprintRes> createdBlueprint = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINTS),
                new HttpEntity<>(blueprint),
                BlueprintRes.class);
        assertThat(createdBlueprint.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return createdBlueprint.getBody();
    }

    private void publishDocumentationOnlyVersion(String blueprintUuid, String version) {
        PublishBlueprintVersionCommandRes command = new PublishBlueprintVersionCommandRes();
        PublishBlueprintVersionCommandRes.BlueprintVersion blueprintVersion = new PublishBlueprintVersionCommandRes.BlueprintVersion();
        blueprintVersion.setName("documentation-" + version);
        blueprintVersion.setDescription("release notes");
        blueprintVersion.setReadme("# Documentation");
        blueprintVersion.setVersionNumber(version);
        blueprintVersion.setCreatedBy("it-created-by");
        PublishBlueprintVersionCommandRes.BlueprintVersion.Blueprint blueprintRef =
                new PublishBlueprintVersionCommandRes.BlueprintVersion.Blueprint();
        blueprintRef.setUuid(blueprintUuid);
        blueprintVersion.setBlueprint(blueprintRef);
        command.setBlueprintVersion(blueprintVersion);
        ResponseEntity<PublishBlueprintVersionResponseRes> published = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS_PUBLISH),
                new HttpEntity<>(command),
                PublishBlueprintVersionResponseRes.class);
        assertThat(published.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(published.getBody().getBlueprintVersion().getSpec()).isEqualTo("odm-blueprint-documentation");
    }

    /**
     * Stores a documentation-only version through the CRUD API, as kept from before a repository was linked.
     */
    private void createDocumentationOnlyVersion(BlueprintRes blueprint, String version) {
        BlueprintVersionRes versionRes = new BlueprintVersionRes();
        versionRes.setName(blueprint.getName() + "-" + version);
        versionRes.setDescription("version " + version);
        versionRes.setReadme("# Documentation");
        versionRes.setVersionNumber(version);
        versionRes.setSpec("odm-blueprint-documentation");
        versionRes.setSpecVersion("1.0.0");
        versionRes.setBlueprint(blueprint);
        versionRes.setContent(OBJECT_MAPPER.createObjectNode());

        ResponseEntity<BlueprintVersionRes> createdVersion = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINT_VERSIONS),
                new HttpEntity<>(versionRes),
                BlueprintVersionRes.class);
        assertThat(createdVersion.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private void linkRepository(String blueprintUuid, String displayName) {
        BlueprintRes.BlueprintRepoRes source = buildBlueprintRepo();
        BlueprintUpdateDocumentationFieldsCommandRes.BlueprintRepo repo =
                new BlueprintUpdateDocumentationFieldsCommandRes.BlueprintRepo();
        repo.setExternalIdentifier(source.getExternalIdentifier());
        repo.setName(source.getName());
        repo.setDescription(source.getDescription());
        repo.setManifestRootPath(source.getManifestRootPath());
        repo.setDescriptorTemplatePath(source.getDescriptorTemplatePath());
        repo.setReadmePath(source.getReadmePath());
        repo.setRemoteUrlHttp(source.getRemoteUrlHttp());
        repo.setRemoteUrlSsh(source.getRemoteUrlSsh());
        repo.setDefaultBranch(source.getDefaultBranch());
        repo.setProviderType(source.getProviderType());
        repo.setProviderBaseUrl(source.getProviderBaseUrl());
        repo.setOwnerId(source.getOwnerId());
        repo.setOwnerType(source.getOwnerType());
        BlueprintUpdateDocumentationFieldsCommandRes command = new BlueprintUpdateDocumentationFieldsCommandRes();
        command.setUuid(blueprintUuid);
        command.setDisplayName(displayName + "-display");
        command.setDescription(displayName + "-description");
        command.setBlueprintRepo(repo);
        ResponseEntity<String> response = rest.postForEntity(
                apiUrl(RoutesV2.BLUEPRINTS, "/update-documentation-fields"),
                new HttpEntity<>(command, jsonHeaders()),
                String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private BlueprintRes.BlueprintRepoRes buildBlueprintRepo() {
        BlueprintRes.BlueprintRepoRes blueprintRepo = new BlueprintRes.BlueprintRepoRes();
        blueprintRepo.setExternalIdentifier("source-blueprint-repository");
        blueprintRepo.setName("source-blueprint-repository");
        blueprintRepo.setDescription("source");
        blueprintRepo.setManifestRootPath("/manifest.yaml");
        blueprintRepo.setDescriptorTemplatePath("templates/descriptor.json.vm");
        blueprintRepo.setReadmePath("/README.md");
        blueprintRepo.setRemoteUrlHttp("https://github.com/org/source-blueprint-repository.git");
        blueprintRepo.setRemoteUrlSsh("git@github.com:org/source-blueprint-repository.git");
        blueprintRepo.setDefaultBranch("main");
        blueprintRepo.setProviderType(BlueprintRepoProviderTypeRes.GITHUB);
        blueprintRepo.setProviderBaseUrl("https://github.com");
        blueprintRepo.setOwnerId("org");
        blueprintRepo.setOwnerType(BlueprintRepoOwnerTypeRes.ORGANIZATION);
        return blueprintRepo;
    }

    private BlueprintRes.BlueprintRepoRes buildModuleBlueprintRepo() {
        BlueprintRes.BlueprintRepoRes blueprintRepo = buildBlueprintRepo();
        blueprintRepo.setDescriptorTemplatePath(null);
        return blueprintRepo;
    }

    private JsonNode manifestMonorepoNoComposition() throws Exception {
        try (InputStream inputStream = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream("manifest/example-2.1-monorepo-no-composition.yaml")) {
            return YAML_OBJECT_MAPPER.readTree(inputStream);
        }
    }

    private void writeSourceBlueprintFiles(Path sourceDir) throws IOException {
        for (String resourcePath : SOURCE_REPO_RESOURCE_FILES) {
            String relativePath = resourcePath.replaceFirst("^instantiate/source-repo/", "");
            Path destination = sourceDir.resolve(relativePath);
            if (destination.getParent() != null) {
                Files.createDirectories(destination.getParent());
            }
            try (InputStream inputStream = Thread.currentThread().getContextClassLoader()
                    .getResourceAsStream(resourcePath)) {
                Files.copy(inputStream, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-odm-gpauth-type", "PAT");
        headers.set("x-odm-gpauth-param-token", "test-token");
        headers.set("x-odm-gpauth-param-username", "test-user");
        return headers;
    }

    private void deleteCreatedBlueprint(String blueprintUuid) {
        if (blueprintUuid != null) {
            rest.delete(apiUrl(RoutesV2.BLUEPRINTS, "/" + blueprintUuid));
        }
    }

    private record BlueprintPair(String blueprintUuid, String blueprintName) {
    }

    private record ModuleBlueprint(String blueprintUuid, String blueprintName, String versionNumber) {
        ModuleBlueprint withVersion(String version) {
            return new ModuleBlueprint(blueprintUuid, blueprintName, version);
        }
    }
}
