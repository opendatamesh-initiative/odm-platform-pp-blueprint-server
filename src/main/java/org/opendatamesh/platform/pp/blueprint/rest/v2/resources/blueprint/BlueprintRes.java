package org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprint;

import io.swagger.v3.oas.annotations.media.Schema;
import org.opendatamesh.platform.pp.blueprint.rest.v2.resources.label.LabelRes;
import org.opendatamesh.platform.pp.blueprint.utils.resources.VersionedRes;

import java.util.List;

@Schema(name = "blueprints")
public class BlueprintRes extends VersionedRes {

    @Schema(description = "The unique identifier of the blueprint")
    private String uuid;

    @Schema(description = "The name of the blueprint")
    private String name;

    @Schema(description = "The name used as display name of the blueprint")
    private String displayName;

    @Schema(description = "The description of the blueprint", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String description;

    @Schema(description = "Markdown README of the blueprint, stored in the catalog (not read from Git). "
            + "Documentation-only blueprints (no blueprintRepo) use it as their main documentation; "
            + "for Git-backed blueprints the README of the selected version takes precedence when not empty.",
            requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String readme;

    @Schema(
            description = "Catalog blueprint type: BLUEPRINT is the root Blueprint; MODULE is the Blueprint module (component)",
            requiredMode = Schema.RequiredMode.REQUIRED,
            allowableValues = {"BLUEPRINT", "MODULE"}
    )
    private BlueprintTypeRes blueprintType;

    @Schema(description = "The Git repository of the blueprint. Omit (null) to register a documentation-only blueprint: "
            + "versions, tags, parameters, instantiation, data product updates and repository content are not available "
            + "until a repository is linked.",
            requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private BlueprintRepoRes blueprintRepo;

    @Schema(description = "Catalog labels assigned to this blueprint")
    private List<LabelRes> labels;

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }
    
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
    
    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getReadme() {
        return readme;
    }

    public void setReadme(String readme) {
        this.readme = readme;
    }

    public BlueprintTypeRes getBlueprintType() {
        return blueprintType;
    }

    public void setBlueprintType(BlueprintTypeRes blueprintType) {
        this.blueprintType = blueprintType;
    }

    public BlueprintRepoRes getBlueprintRepo() {
        return blueprintRepo;
    }

    public void setBlueprintRepo(BlueprintRepoRes blueprintRepo) {
        this.blueprintRepo = blueprintRepo;
    }

    public List<LabelRes> getLabels() {
        return labels;
    }

    public void setLabels(List<LabelRes> labels) {
        this.labels = labels;
    }

    @Schema(name = "blueprint_repositories")
    public static class BlueprintRepoRes {

    @Schema(description = "The unique identifier of the blueprint repository")
    private String uuid;

    @Schema(description = "The external identifier of the repository in the Git provider (e.g., repository name or ID)")
    private String externalIdentifier;

    @Schema(description = "The name of the repository")
    private String name;

    @Schema(description = "Optional description of the repository")
    private String description;

    @Schema(description = "The root path where the manifest are located in the repository")
    private String manifestRootPath;

    @Schema(description = "The path where the descriptor template is located in the repository")
    private String descriptorTemplatePath;

    @Schema(description = "The path where the readme is located in the repository")
    private String readmePath;

    @Schema(description = "The HTTP URL for cloning the repository", example = "https://github.com/my-company/data-product-repo.git")
    private String remoteUrlHttp;

    @Schema(description = "The SSH URL for cloning the repository", example = "git@github.com:my-company/data-product-repo.git")
    private String remoteUrlSsh;

    @Schema(description = "The default branch of the repository", example = "main")
    private String defaultBranch;

    @Schema(description = "The Git provider type hosting the repository", example = "GITHUB", allowableValues = {"AZURE", "BITBUCKET", "GITHUB", "GITLAB"})
    private BlueprintRepoProviderTypeRes blueprintRepoProviderType;

    @Schema(description = "The base URL of the Git provider", example = "https://github.com")
    private String providerBaseUrl;

    @Schema(description = "The owner identifier of the repository in the Git provider", example = "my-company")
    private String ownerId;

    @Schema(description = "The owner type of the repository", example = "ORGANIZATION", allowableValues = {"ORGANIZATION", "ACCOUNT"})
    private BlueprintRepoOwnerTypeRes ownerType;

    @Schema(description = "The UUID of the associated blueprint")
    private String blueprintUuid;

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public String getExternalIdentifier() {
        return externalIdentifier;
    }

    public void setExternalIdentifier(String externalIdentifier) {
        this.externalIdentifier = externalIdentifier;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getManifestRootPath() {
        return manifestRootPath;
    }

    public void setManifestRootPath(String manifestRootPath) {
        this.manifestRootPath = manifestRootPath;
    }

    public String getDescriptorTemplatePath() {
        return descriptorTemplatePath;
    }

    public void setDescriptorTemplatePath(String descriptorTemplatePath) {
        this.descriptorTemplatePath = descriptorTemplatePath;
    }

    public String getReadmePath() {
        return readmePath;
    }

    public void setReadmePath(String readmePath) {
        this.readmePath = readmePath;
    }

    public String getRemoteUrlHttp() {
        return remoteUrlHttp;
    }

    public void setRemoteUrlHttp(String remoteUrlHttp) {
        this.remoteUrlHttp = remoteUrlHttp;
    }

    public String getRemoteUrlSsh() {
        return remoteUrlSsh;
    }

    public void setRemoteUrlSsh(String remoteUrlSsh) {
        this.remoteUrlSsh = remoteUrlSsh;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public void setDefaultBranch(String defaultBranch) {
        this.defaultBranch = defaultBranch;
    }

    public BlueprintRepoProviderTypeRes getProviderType() {
        return blueprintRepoProviderType;
    }

    public void setProviderType(BlueprintRepoProviderTypeRes blueprintRepoProviderType) {
        this.blueprintRepoProviderType = blueprintRepoProviderType;
    }

    public String getProviderBaseUrl() {
        return providerBaseUrl;
    }

    public void setProviderBaseUrl(String providerBaseUrl) {
        this.providerBaseUrl = providerBaseUrl;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public BlueprintRepoOwnerTypeRes getOwnerType() {
        return ownerType;
    }

    public void setOwnerType(BlueprintRepoOwnerTypeRes ownerType) {
        this.ownerType = ownerType;
    }

    public String getBlueprintUuid() {
        return blueprintUuid;
    }

    public void setBlueprintUuid(String blueprintUuid) {
        this.blueprintUuid = blueprintUuid;
    }

    }
}
