# SPDD Analysis: Documentation-only blueprints

> **Scope note:** This feature spans `odm-platform-pp-blueprint-server` (optional repository, documentation-only versions, guards on version use) and `blindata-ui` (new UI 2.x and classic UI 1.x: registration, publish page, detail page, markers, builder chip). The version kinds are documented in `docs/service/blueprint-versions.md`. BDMD-5492 (change the parameters of a data product) builds on it.

## Original Business Requirement

BDMD-5491

A Platform Engineer wants to register blueprints in the catalog without wiring a Git repository, so that existing blueprints can be catalogued as they are, without Git permissions.

Acceptance criteria:

1. A blueprint can be registered as a catalog entry without a repository; instantiation is not available for it.
2. Its documentation (README) can be imported.
3. No Git permissions or Git provider configuration are needed.
4. The Help Center describes the feature.

## Where we start from

- `Blueprint.blueprintRepo` is a nullable 1:1, but registration and edit required it, and the UI required a Git provider, a secret and a repository.
- A blueprint version (`blueprints_versions`) holds `name`, `description` (release notes), `readme`, `tag`, `content` (the manifest, required), `version_number`, `spec` and `spec_version`. For a Git blueprint the UI reads the manifest and the README at a tag or branch and posts both; the server stores the README as an immutable snapshot and reads `version_number`, `spec` and `spec_version` from the manifest.
- A data product is linked to a blueprint only through the top-level `blueprint` block of its descriptor (written at instantiation and update). Nothing else stores the link.
- Without a repository, the publish page, instantiation picker and repository-content endpoints dead-ended or failed (500 on repository content).

## Solution

### Concepts

- **Documentation-only blueprint:** `blueprintRepo == null` is the mode. No flag and no new `BlueprintType`; MODULEs are allowed.
- **Documentation-only version:** a version published for a blueprint without a repository. It holds a README and a semver version number, no manifest.
- **Version kind = `spec`:** `odm-blueprint-manifest` for Git versions, `odm-blueprint-documentation` for documentation-only versions. Set by the server at publish time and never changed.
- **Lineage:** only the descriptor `blueprint` block. A data product is linked to a documentation-only version by writing the block by hand, with at least `blueprintUuid`, `blueprintName` and `blueprintVersionNumber`.
- **Linking a Git repository later:** the blueprint becomes a Git blueprint. Versions already published stay documentation only.

### Feature matrix

| Feature | Documentation-only blueprint |
|---|---|
| Catalog list, search, labels, delete | Enabled, "Documentation only" chip on cards |
| Register, edit configuration | Enabled without a repository and without a Git provider |
| Publish versions with a README | Enabled: version number (semver) and README required |
| Version selector, README of the selected version, versions list | Enabled, "Documentation only" marker |
| Referenced by a data product descriptor | Enabled; the data product publishes (protected resources not applicable) |
| Parameters, instantiation, data product update, composition | Disabled in the UI, 400 on the server |
| Repository content read and init | 400 "Blueprint does not have an associated repository" |
| Link a Git repository later | Enabled, one way |
| Unlink a repository, tags, CSV or bulk import, issues and support | Out of scope |

### Server (`odm-platform-pp-blueprint-server`)

- **Registration and edit:** `blueprintRepo` is optional in `POST /blueprints/register` and `POST /blueprints/update-documentation-fields`; repository and type/descriptor-path validation run only when a repository is present (all-or-nothing as before). Sending a repository in `update-documentation-fields` links Git.
- **Publish** (`PublishBlueprintVersion`) has two paths, chosen by the blueprint, never by the client:
  - no repository: `readme` and a semver `versionNumber` required, non-empty `content` rejected; the server sets `spec = odm-blueprint-documentation`, `specVersion = 1.0.0`, `tag = null`, `content = {}`. Manifest autofill, validation and module/composition checks are skipped;
  - repository: unchanged, from the manifest; empty content → 400 "This blueprint has a Git repository: versions are published from its manifest".
  - The duplicate version check (409) applies to both. The response carries `versionNumber`.
- **Guards on version use:** instantiation and data product update reject a documentation-only version (target or current) with 400; composition reports "references a documentation-only version, which cannot be composed"; `EvaluateProtectedResourcesIntegrity` returns "not applicable", so a data product pointing at one still publishes.
- **API:** `GET /blueprints-versions` returns `spec` and `specVersion` in `BlueprintVersionShortRes` (JPA projection on existing columns), so clients can mark the kind in lists and pickers.
- **Model:** `ManifestSpec` gains `ODM_BLUEPRINT_DOCUMENTATION`, its spec version, the shared `SEMVER` pattern and `isDocumentationOnly()`.
- **No migration:** the existing `blueprints_versions` columns hold everything. The agent is unchanged: the publish handler only checks permissions.

### UI (`blindata-ui`, new UI 2.x and classic UI 1.x)

- **Register:** a Management choice, **Git repository** or **Documentation only**. Documentation only needs no Git fields or secrets (2 steps in the new UI wizard instead of 3). With no Git provider configured only Documentation only is offered, with a link to the agent settings.
- **Detail page:** an info alert "This blueprint is documentation only…" with **Link a Git repository**; the empty state **Publish first version**; the version selector and README of the selected version as for Git blueprints. Create data product and Parameters follow the kind of the selected version.
- **Publish page**, documentation-only variant: title, **Version** (semver), release notes, **README** with **Load from .md file**; inline errors for an invalid or existing version; hint "Highest published version: X" (also on the Git form).
- **Markers:** "Documentation only" chip on list cards, the versions list and the versions card.
- **Edit configuration:** management cards; linking Git warns that published versions stay documentation only and that it cannot be undone.
- **Instantiation:** the blueprint picker excludes blueprints without a repository; the version step excludes documentation-only versions.
- **Builder chip** (selection toolbar): reads only the descriptor. On a Git version, "update available" counts only newer Git versions and opens the update wizard as before. On a documentation-only version, a newer version shows "Newer version available" and opens the blueprint detail, not the wizard. The update wizard keeps the existing access check.
- Shared constants: `BlueprintManagementModes` (GIT, DOCUMENTATION_ONLY) and the documentation-only spec value. The new UI publish page uses design-system fields (`DescribedFieldsSection`, `Field`, `TextInput`).

### Help Center (`blindata-site-docs`)

Registration with the two management modes, publishing documentation-only versions with a README, linking a data product by hand through the descriptor `blueprint` block, and what happens when a Git repository is linked later. The pages describe the classic UI; moving the docs to the new UI is a site-wide task for the 2.x release.

## Decisions

### D1: What a documentation-only blueprint is

- **Decided:** a native catalog entry with `blueprintRepo == null`, documentation and versions, and no Git at any step.
- *Alternatives:* a registry-style "skip repository initialization" entry (a workaround, not a documented catalog entry); a new `BlueprintType` or flag (redundant with the repository being absent).

### D2: Versions and README

- **Decided:** documentation-only blueprints have **versions**, and the README belongs to the version, required and immutable after publish (as for Git versions). To change it, publish a new version. Version numbers are semver.
- *Alternatives:* a README on the blueprint without versions (new column and migration, a second README concept, nothing for data products to point at); an editable README (differs from Git versions).

### D3: How the version kind is recorded

- **Decided:** `spec`, set by the server at publish time from the blueprint and frozen: `odm-blueprint-documentation` (`specVersion 1.0.0`) without a repository, `odm-blueprint-manifest` from the manifest with one. Documented in `docs/service/blueprint-versions.md`.
- *Alternatives:* derive the kind from "the blueprint has no repository" (wrong once a repository is linked: old versions still have no manifest); let the client choose it (could publish a manifest-less "Git" version).

### D4: Linking a data product to a blueprint

- **Decided:** only through the descriptor `blueprint` block, written by instantiation or, for documentation-only versions, by hand. A descriptor naming a version that doesn't exist fails the publish-time check, as before.
- *Alternatives:* a link stored on the registry data product with a link dialog in the builder (two sources of lineage that can drift, a registry migration and extra agent permissions).

### D5: Linking a Git repository later

- **Decided:** allowed and one way. Existing documentation-only versions stay as history: listed with the marker, README readable, descriptors still resolve; they can't be instantiated or used as an update target and don't count for "update available". New versions come from Git; a clashing number gets the existing 409, and the publish page hints the highest version.
- *Alternatives:* delete the versions on upgrade (loses history, breaks descriptor links); block the upgrade while versions exist (blocks the path from catalog entry to template); unlink a repository (would orphan Git versions).

### D6: Parameters on documentation-only versions

- **Decided:** out of scope; `content` must be empty. A later option is loading parameters from a manifest file on the publish page.

### D7: Both UIs

- **Decided:** the new UI and the classic UI both ship the feature; the classic UI with the minimum changes. The Help Center describes the classic UI.

## Known limitations

- **First 100 versions:** the highest-version hint and the client-side duplicate check look at the first page of 100 versions. The server duplicate check (409) is complete.
- **Git publish creates the tag before publishing:** if the version number clashes, the publish is rejected but the tag stays in the template repository. Existing behaviour, to fix separately.
- **No UI help for writing the descriptor block by hand.**
- **Instantiation version filter** is covered by unit tests only.

## Verification

- Server ITs: register and edit without a repository (blueprint and module), link a repository later; publish documentation only (success, missing README, invalid semver, non-empty content, duplicate), Git publish without a manifest; `spec` in the versions list; instantiation, data product update and composition rejected; repository content read and init 400; protected-resources evaluation never blocks. Unit test for `EvaluateProtectedResourcesIntegrity`.
- UI unit tests: publish page (validation, command), register and edit flows, picker and instantiation step, builder chip resolution.
- Manual end-to-end in both UIs: register a documentation-only blueprint, publish 1.0.0 and 1.1.0 (validation, duplicate, hint), switch versions, link Git and publish 1.2.0 from the manifest, builder chip on a branch pointing at a documentation-only version, a data product linked only through its descriptor and released with its policies.
