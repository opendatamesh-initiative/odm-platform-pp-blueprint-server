# Blueprint versions: Git and documentation-only

A blueprint version is either published from a **Git repository** (from its manifest) or is **documentation only** (a README, no repository). The kind is recorded in the version's `spec` field.

Related:

- [Blueprint process](blueprint-process.md) — instantiate and update, which need a Git version
- [Blueprint manifest](../../src/main/java/org/opendatamesh/platform/pp/blueprint/manifest/README.md) — the manifest a Git version is published from
- API: `POST /api/v2/pp/blueprint/blueprints-versions/publish`

---

## `spec` tells the two kinds apart

| Blueprint | Version kind | `spec` | `specVersion` | `content` | `tag` | `versionNumber` | `readme` |
|:----------|:-------------|:-------|:--------------|:----------|:------|:----------------|:---------|
| Has a repository (`blueprintRepo` set) | Git | `odm-blueprint-manifest` | from the manifest (e.g. `1.0.0`) | the manifest | the source release tag | from the manifest | required only if the repository sets a README path |
| No repository (`blueprintRepo` null) | Documentation only | `odm-blueprint-documentation` | `1.0.0` | `{}` | `null` | required, semver | required |

**Decision (BDMD-5491).** `spec` is the discriminator between the two kinds. There is no separate flag or type.

- The **server** sets it at publish time, from the blueprint: a blueprint without a repository publishes `odm-blueprint-documentation`; one with a repository publishes `odm-blueprint-manifest`, read from its manifest. The client never chooses it.
- It **never changes** after publishing. When a Git repository is later linked to a documentation-only blueprint, the versions already published keep `odm-blueprint-documentation`; new versions are published from the manifest as `odm-blueprint-manifest`. Linking cannot be undone.
- Code checks the kind with `ManifestSpec.isDocumentationOnly(version)`; the values are in `ManifestSpec` (`ODM_BLUEPRINT_MANIFEST`, `ODM_BLUEPRINT_DOCUMENTATION`, `ODM_BLUEPRINT_DOCUMENTATION_SPEC_VERSION`).

## Publishing

`PublishBlueprintVersion` picks the path from the blueprint:

- **No repository** → documentation only. `readme` and a semantic `versionNumber` (e.g. `1.0.0`) are required, `content` must be empty or omitted. The server sets `spec`, `specVersion`, `tag` and `content` as in the table.
- **Repository** → manifest, as before: `content` is required (empty content → 400 "This blueprint has a Git repository: versions are published from its manifest"); `versionNumber`, `spec` and `specVersion` are read from the manifest.
- A version number that already exists for the blueprint → 409, for both kinds.

## What a documentation-only version can do

| Operation | Documentation-only version |
|:----------|:---------------------------|
| List and read (README) | Yes; `GET .../blueprints-versions` returns `spec` and `specVersion` so clients can mark it |
| Referenced by a data product descriptor (`blueprint` block) | Yes; the protected-resources check is not applicable, so the data product publishes |
| Instantiate | No, 400 |
| Update a data product from or to it | No, 400 |
| Compose as a module | No, reported as "references a documentation-only version, which cannot be composed" |
| Repository content endpoints | No, 400 when the blueprint has no repository |
