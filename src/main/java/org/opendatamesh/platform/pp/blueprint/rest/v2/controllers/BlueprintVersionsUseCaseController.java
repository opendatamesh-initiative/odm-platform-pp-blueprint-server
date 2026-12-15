package org.opendatamesh.platform.pp.blueprint.rest.v2.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.BlueprintVersionUseCasesService;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.BlueprintVersionRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.publish.PublishBlueprintVersionCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.publish.PublishBlueprintVersionResponseRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedocumentationfields.UpdateBlueprintVersionDocumentationFieldsCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedocumentationfields.UpdateBlueprintVersionDocumentationFieldsReponseRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductCommandRes;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.updatedataproduct.UpdateDataProductResultRes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/api/v2/pp/blueprint/blueprints-versions", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Blueprint versions use cases", description = "Public blueprint version publication and related flows")
public class BlueprintVersionsUseCaseController {

    @Autowired
    private BlueprintVersionUseCasesService blueprintVersionUseCasesService;

    @Operation(summary = "Publish a blueprint version", description = "Creates a new blueprint version using semantic validation. "
            + "The blueprint decides the kind of version: for a blueprint with a repository the manifest content is validated and "
            + "spec, specVersion and versionNumber are read from it; for a blueprint without a repository a documentation-only "
            + "version is created: readme and versionNumber (semver) are required, content must be omitted or empty, and the server "
            + "sets spec odm-blueprint-documentation, specVersion 1.0.0, tag null and an empty content.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "Blueprint published successfully",
                    content = @Content(schema = @Schema(implementation = PublishBlueprintVersionResponseRes.class))),
            @ApiResponse(responseCode = "400", description = "Invalid request (including semantic validation failure; for a documentation-only blueprint: missing readme, missing or invalid versionNumber, or non-empty content)"),
            @ApiResponse(responseCode = "409", description = "Conflict (e.g. duplicate blueprint version name or version number)"),
            @ApiResponse(responseCode = "500", description = "Internal server error")
    })
    @PostMapping("/publish")
    @ResponseStatus(HttpStatus.CREATED)
    public PublishBlueprintVersionResponseRes publishBlueprintVersion(
            @Parameter(description = "Publication command", required = true)
            @RequestBody PublishBlueprintVersionCommandRes command
    ) {
        return blueprintVersionUseCasesService.publishBlueprintVersion(command);
    }

    @Operation(summary = "Update blueprint version documentation fields", description = "Updates name and description of a blueprint version")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Blueprint version updated successfully",
                    content = @Content(schema = @Schema(implementation = BlueprintVersionRes.class))),
            @ApiResponse(responseCode = "400", description = "Invalid request"),
            @ApiResponse(responseCode = "404", description = "Blueprint version not found"),
            @ApiResponse(responseCode = "500", description = "Internal server error")
    })
    @PostMapping("/update-documentation-fields")
    public UpdateBlueprintVersionDocumentationFieldsReponseRes updateBlueprintVersionDocumentationFields(
            @Parameter(description = "Documentation update command", required = true)
            @RequestBody UpdateBlueprintVersionDocumentationFieldsCommandRes command
    ) {
        return blueprintVersionUseCasesService.updateBlueprintVersionDocumentationFields(command);
    }

    @Operation(
            summary = "Update a data product repository from a new blueprint version",
            description = "Creates a temporary update branch from the current data-product checkpoint tag, "
                    + "renders the next blueprint version, tags the next checkpoint, pushes branch and tag, "
                    + "and optionally opens a pull request (best-effort). "
                    + "When nextVersionNumber equals currentVersionNumber, the same version is rendered again "
                    + "with the given parameters (parameters-only update). "
                    + "The current checkpoint is the highest revision of blueprint-v<current> (blueprint-v<current>, "
                    + "-r2, -r3, ...) whose descriptor blueprint block matches the one on the root target's "
                    + "integration branch; the new checkpoint is the first free revision of blueprint-v<next>, "
                    + "and the update branch is update/<new checkpoint>. Skipped revisions and a missing match "
                    + "are reported as warnings."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Data product updated successfully (warnings may be present for side-operation failures)",
                    content = @Content(schema = @Schema(implementation = UpdateDataProductResultRes.class))),
            @ApiResponse(responseCode = "400", description = "Invalid request, validation failure, or Git operation failure"),
            @ApiResponse(responseCode = "404", description = "Blueprint or blueprint version not found"),
            @ApiResponse(responseCode = "500", description = "Internal server error")
    })
    @PostMapping("/update-data-product")
    @ResponseStatus(HttpStatus.OK)
    public UpdateDataProductResultRes updateDataProduct(
            @Parameter(description = "Update data product command", required = true)
            @RequestBody UpdateDataProductCommandRes command,
            @Parameter(description = "HTTP headers for Git provider authentication")
            @RequestHeader HttpHeaders headers
    ) {
        return blueprintVersionUseCasesService.updateDataProduct(command, headers);
    }
}
