package org.opendatamesh.platform.pp.blueprint.rest.v2.resources.blueprintversion.usecases.publish;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "publish_blueprint_version_command")
public class PublishBlueprintVersionCommandRes {

    private BlueprintVersion blueprintVersion;

    public static class BlueprintVersion {
        private String name;
        private String description;
        @Schema(description = "The readme of the blueprint version. Required for documentation-only blueprints "
                + "(without a repository), and for Git blueprints whose repository declares a readmePath")
        private String readme;
        @Schema(description = "The Git tag of the version. Ignored for documentation-only blueprints (stored as null)")
        private String tag;
        @Schema(description = "The manifest specification. Ignored for documentation-only blueprints: the server sets "
                + "odm-blueprint-documentation")
        private String spec;
        @Schema(description = "The manifest specification version. Ignored for documentation-only blueprints: the server sets 1.0.0")
        private String specVersion;
        @Schema(description = "The version number (semantic version MAJOR.MINOR.PATCH, optional pre-release and build). "
                + "Used only for documentation-only blueprints (without a repository), where it is required. "
                + "Ignored for Git blueprints: the version number is read from the manifest")
        private String versionNumber;
        @Schema(description = "The manifest content. For documentation-only blueprints it must be omitted or an empty object "
                + "(the server stores an empty object)")
        private JsonNode content;
        private String createdBy;
        private Blueprint blueprint;

        public static class Blueprint {
            private String name;
            private String uuid;

            public String getName() {
                return name;
            }
    
            public void setName(String name) {
                this.name = name;
            }
            
            public String getUuid() {
                return uuid;
            }
    
            public void setUuid(String uuid) {
                this.uuid = uuid;
            }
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
        
        public String getReadme() {
            return readme;
        }

        public void setReadme(String readme) {
            this.readme = readme;
        }
        
        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }
        
        public String getSpec() {
            return spec;
        }

        public void setSpec(String spec) {
            this.spec = spec;
        }
        
        public String getSpecVersion() {
            return specVersion;
        }

        public void setSpecVersion(String specVersion) {
            this.specVersion = specVersion;
        }
        
        public String getVersionNumber() {
            return versionNumber;
        }

        public void setVersionNumber(String versionNumber) {
            this.versionNumber = versionNumber;
        }

        public JsonNode getContent() {
            return content;
        }

        public void setContent(JsonNode content) {
            this.content = content;
        }

        @Schema(description = "The user id who created the blueprint version")
        public String getCreatedBy() {
            return createdBy;
        }

        public void setCreatedBy(String createdBy) {
            this.createdBy = createdBy;
        }

        public Blueprint getBlueprint() {
            return blueprint;
        }

        public void setBlueprint(Blueprint blueprint) {
            this.blueprint = blueprint;
        }
    }

    public BlueprintVersion getBlueprintVersion() {
        return blueprintVersion;
    }

    public void setBlueprintVersion(BlueprintVersion blueprintVersion) {
        this.blueprintVersion = blueprintVersion;
    } 
}
