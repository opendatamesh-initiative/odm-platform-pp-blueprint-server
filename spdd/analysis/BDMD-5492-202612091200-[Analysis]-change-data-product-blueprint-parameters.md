# SPDD Analysis: Change the blueprint parameters of a data product

> **Scope note:** This feature spans `odm-platform-pp-blueprint-server` (parameters-only update, checkpoint revisions and resolution) and `blindata-ui` (Parameters action on the blueprint chip, update wizard in parameters mode). It builds on BDMD-5127 (tag-based 3-way merge update) and BDMD-5491 (blueprint lineage read from the descriptor). The process is documented in `docs/service/blueprint-process.md`.

## Original Business Requirement

BDMD-5492

A Data Product Owner instantiated (or updated) a data product from a blueprint and later finds that some parameter values were wrong. They want to change the parameters and get a PR on the data-product repository (or repositories) that re-renders the blueprint with the new values, without losing the work already done in the repository.

Acceptance criteria:

1. The Data Product Owner can change the parameters used to instantiate or update the data product.
2. The change reuses the version-update flow (update branch, PR, merge).
3. Work already done is not lost; conflicts are handled in the PR.
4. The current parameters and their history are visible.

## How the version update works (what is reused)

`POST /api/v2/pp/blueprint/blueprints-versions/update-data-product` → `UpdateDataProductFromBlueprintVersion`:

- Opens each target repository at the checkpoint tag of the current render (the commit holding the pure blueprint output, before user edits).
- Cleans the tree and re-renders the next version with the given parameters, modules, descriptor and lineage (`descriptor.blueprint`, with the resolved `parameters`).
- Commits on an update branch, tags the next checkpoint, pushes both, and optionally opens a PR to the integration branch.
- Because the update branch starts from the checkpoint, the PR contains only blueprint-driven changes and Git's 3-way merge keeps user work (AC3).

Before this story, a parameters-only change was blocked by:

| Where | Problem |
|---|---|
| `validateCommand` | rejected `current == next` version. |
| Checkpoint naming | the tag `blueprint-v<version>` already exists for the version, so a new render of the same version cannot be tagged. |
| Update branch naming | `update/blueprint-v<version>` collides on a second change or with a still-open branch. |
| Current checkpoint lookup | after a parameters change, the current render is no longer `blueprint-v<version>`; the next update (parameters or version) would start from the old render and the PR would re-propose the old values. |
| An abandoned version-update PR | leaves `blueprint-v<next>` behind; a new attempt cannot reuse the name. |

## Solution

### Server: generalise the update, no new endpoint

- **Parameters-only update** = `nextVersionNumber == currentVersionNumber` on the same endpoint and request. Commit message and PR title: "Change blueprint parameters (blueprint X@1.2.0, checkpoint blueprint-v1.2.0-r2)".
- **Checkpoint revisions.** `blueprint-v<version>` for the first render of a version, then the first free of `blueprint-v<version>-r2`, `-r3`, …; update branch `update/<checkpoint tag>`. One rule for version updates and parameters-only updates (it also fixes abandoned version-update tags). Computed once from the root target repository's tags (provider tag listing, paginated) and used on every target, so all repositories of one update share the checkpoint name.
- **Current checkpoint resolution (descriptor match).** On the root target, read the descriptor `blueprint` block on the integration branch (the target's `branch`, else the repository default branch). It must record the request's blueprint and current version, otherwise 400. Walk the revisions of `blueprint-v<current>` from the highest down and take the first whose descriptor `blueprint` block (version uuid, version number, parameters) equals the branch's. That is the last render that reached the branch. Higher revisions are reported as warnings (open or abandoned update PR). If none matches (block edited by hand), fall back to `blueprint-v<current>` with a warning.
- **Descriptor without a `blueprint` block** (data products instantiated before lineage enrichment): a version update falls back to `blueprint-v<current>` with a warning, as before revisions existed; a parameters-only update is refused (400), since there is nothing to compare. An unparseable descriptor on the branch is a 400 naming the file and branch.
- Warnings are returned in the existing response `warnings`.

### UI

- The blueprint chip in the data product builder opens a menu: **Open blueprint**, **Update to v<X>** (stewardship and a newer published version; disabled on a tag pointer), **Parameters** (always; read-only without stewardship or on a tag pointer).
- **Parameters** opens the update wizard in parameters mode: no version step, current version as next version, values prefilled from the descriptor, reserved `dp*` parameters read-only, **Change** enabled only when a value differs, optional PR. The result step lists the server warnings.

## Decisions

### D1: Checkpoint and branch naming

- **Decided:** `blueprint-v<version>`, then `-r2`, `-r3`, …; branch `update/<tag>`. Short, backward compatible, no collisions with abandoned attempts.
- *Alternatives:* `-params-<N>` suffix (longer, reads badly for version updates); timestamp suffix (no tag listing, but unordered and hard to read); a separate rule only for parameters-only updates (leaves abandoned version-update tags unfixed).

### D2: Where the current checkpoint is known

- **Decided:** nowhere new. The server resolves it from the tags and the integration branch (D7); the mechanism stays invisible to users and needs no new descriptor or request field.
- *Alternatives:* a `checkpointTag` property in `descriptor.blueprint` sent back by the UI (extra field users could see and break); a typed field in the descriptor parser (library release); highest tag only (wrong when a PR was abandoned).

### D3: UX

- **Decided:** one **Parameters** action on the blueprint chip menu, next to Open blueprint and Update. It shows the parameters; editing turns it into Change, which runs the update flow. Not in the descriptor editor (parameters belong to the selected branch's render, not to free-text editing).
- *Alternatives:* separate View / Change actions; a separate one-step dialog (duplicates submit, progress and result); a mode toggle in the wizard.

### D4: Reserved `dp*` parameters

- **Decided:** read-only, with the values used before. They come from the data product; changing them would not, for example, rename the repository.
- *Alternatives:* editable (inconsistent output); re-derived from the current data product on every update (silent path/name changes in the PR).

### D5: History (AC4)

- **Decided:** the current parameters are shown from the descriptor; history is the Git history. Every render rewrites `blueprint.parameters` in the descriptor, so each update PR shows old and new values with author and date, `git log -p -- <descriptor>` on the integration branch is the history of what was merged, and each checkpoint tag points to a commit whose descriptor holds the parameters of that render.
- *Alternatives:* parameters in the checkpoint tag message (duplicates the tagged descriptor); an in-app history view listing checkpoints with a parameter diff (follow-up if asked); a database table per data product (new persistence concept, records unmerged attempts).

### D6: Existing `blueprint-v<next>` from an abandoned version-update PR

- **Decided:** handled by D1 (`blueprint-v<next>-r2`).
- *Alternatives:* separate bug; overwrite the pushed tag (rewrites a tag others may have fetched).

### D7: How the server knows a checkpoint reached the integration branch

- **Decided: descriptor match** (above). Each checkpoint commit holds exactly the descriptor the server rendered, `blueprint` block included, and merging its PR brings that block onto the branch unchanged; two revisions with the same parameters render the same files, so either is the same base. It works with depth-1 clones (one of the branch, one per revision tried, usually 1–2) and needs no library change.
- *Alternatives:*
  - Git ancestry (`merge-base --is-ancestor`, JGit `isMergedInto`): wrong for squash and rebase merges and for fast-forward / semi-linear settings on some providers, where the tagged commit never enters the branch history, so every revision would look unmerged and the oldest checkpoint would re-propose old parameters. It also needs full-history clones and a git-utils change.
  - Ancestry first, descriptor match as fallback: covers both, twice the code.
  - Provider API commit listing: no clone, but pages through the whole history and also fails for squash merges.

## Known limitations

- **Squash and rebase merges of update PRs.** Descriptor match finds the right checkpoint, but the PR is merged by Git, which takes the 3-way baseline from history. After a squash or rebase merge the checkpoint commit is not in the branch history, so the merge base is an older checkpoint and the next PR may conflict where it changes the same lines again (typically `blueprint.parameters`). Accepted: update PRs should be merged with a merge commit; otherwise conflicts are resolved in the PR (AC3). Details and a possible future fix (cherry-pick the render diff onto the branch tip when the checkpoint is not an ancestor) in `docs/service/blueprint-process.md`, "Squash and rebase merges of update PRs".
- **Tag listing relies on providers honouring the page size.** The Bitbucket provider in git-utils 1.1.4 returns only its default first page of tags, so on Bitbucket repositories with many tags revisions can be missed. To fix in git-utils.
- **Hand-edited `blueprint` block** matches no checkpoint: the update starts from the first render, with a warning, and the PR may conflict.
- **CI on data-product repositories** must not build on checkpoint tags; exclusions should match the `blueprint-` prefix, which covers `blueprint-v1.2.0` and `blueprint-v1.2.0-r2`.

## Verification

- Unit tests: naming conventions (revision parsing, next free tag), checkpoint resolver (match, skipped revisions, fallback, missing block, unparseable descriptor, 400s), Git port (tag pagination, descriptor reading in JSON and YAML).
- `BlueprintUpdateDataProductControllerIT`: parameters-only success with `-r2`, `-r3` after an open revision with warning, version update after a merged revision, abandoned version tag → `-r2`, branch descriptor on another version → 400, polyrepo parameters-only, descriptor without `blueprint` block, unparseable descriptor.
- `TagBasedThreeWayMergeIT` (real JGit): user edit, parameters-only update, squash merge, then version update starting from the squash-merged revision with a clean merge preview.
- Manual end-to-end test on GitHub: parameters change with PR, merge and change again, open PRs skipped with warnings, user edit preserved, read-only on a tag, hand-edited descriptor fallback, squash merge (limitation above), version update after a parameters change.
