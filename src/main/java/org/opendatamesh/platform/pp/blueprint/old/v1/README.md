# Policy V1 compatibility (`old/v1`)

Temporary adapter so Blueprint can evaluate protected-resources integrity while Policy is still on V1.

Policy V1 cannot consume `DATA_PRODUCT_VERSION_PUBLICATION_REQUESTED` and does not forward Git tag or product repository. This package reconstructs that publication object from Registry, then calls the lasting integrity check.

When Policy V2 dispatches `DATA_PRODUCT_VERSION_PUBLICATION_REQUESTED` with nested root tag + product repo and keyed additional locators/refs, **delete this package**.

Related lasting docs: [Protected resources](../../../../../../../../../../docs/service/protected-resources.md) · [Configuration](../../../../../../../../../../docs/setup/configuration.md)

---

## Purpose

Keep publication-time protected-resource checks working without changing Policy or Notification.

Registry’s own `old/v1` bridge already translates V2 publication into Policy V1 `DATA_PRODUCT_VERSION_CREATION` (descriptor-only payload). Blueprint registers as a Policy engine on that same event. The evaluate payload has no clone metadata, so this adapter fetches Registry and rebuilds the V2 version resource before running the integrity use case.

## Workflow

1. Registry emits V2 `DATA_PRODUCT_VERSION_PUBLICATION_REQUESTED`.
2. Registry’s Policy V1 bridge calls Policy `validateInput` with `DATA_PRODUCT_VERSION_CREATION` and `{ currentState, afterState }`.
3. Policy dispatches to engines registered on `DATA_PRODUCT_VERSION_CREATION`, including Blueprint.
4. Blueprint `POST /api/v1/up/validator/evaluate-policy` receives the V1 object.
5. This package reads FQN + version from `afterState`, fetches Registry (`/api/v2/pp/registry/products`, `/products-versions`), and rebuilds a nested version resource (descriptor, root `dataProductRepo`/`tag`, `additionalDataProductRepos[]`, and `additionalTags[]`).
6. `ProtectedResourcesPolicyValidatorService` maps the reconstructed object to `EvaluateProtectedResourcesIntegrity` and returns a Policy result.

If reconstruction fails (missing identity, Registry down, empty Registry response), evaluation **fails closed**. Missing root tag or root clone URL is not a reconstruction failure; the integrity use case requires those fields only when the recorded parent protects the root target.

### Checking a Git reference before publication

A caller can send `afterState.gitSnapshot` next to `afterState.dataProductVersion`. The Data Product Builder does this from **Validate**, to check the commit it is showing:

```json
{
  "afterState": {
    "dataProductVersion": { "info": {}, "blueprint": {} },
    "gitSnapshot": { "root": { "type": "COMMIT", "name": "<sha>" } }
  }
}
```

- `type` is `TAG`, `BRANCH` or `COMMIT`; `name` is the tag, the branch or the commit SHA.
- Step 5 then reads only the product (for its repositories) from Registry. The lineage comes from the descriptor in the payload, and neither the recorded version nor its tag is used, so the version may be unpublished.
- An incomplete reference is never replaced by the recorded tag: the check fails when the parent blueprint protects the root target.
- Only the root repository has a reference. If the parent blueprint protects files in another repository, the check fails.

`gitSnapshot` is supported only in a Policy V1 `afterState`; Registry’s publication bridge never sends it.

## Components

| Class | Role |
|:------|:-----|
| `ProtectedResourcesValidatorPolicySubscriber` | Registers engine + policy on `DATA_PRODUCT_VERSION_CREATION` |
| `ProtectedResourcesValidatorController` | Policy evaluate endpoint |
| `ReconstructPublicationRequestedService` | V1 payload → Registry fetch → Policy adapter |
| `ProtectedResourcesPolicyValidatorService` | Policy evaluate contract → integrity use case (and back) |
| `PolicyClient` / `PolicyEngineClient` / `PolicyClientsConfiguration` | Policy V1 HTTP registration |
| `PolicyEvaluationRequestRes` / `PolicyEvaluationResultRes` | Policy evaluate DTOs |
| `RegistryClient` / `RegistryClientImpl` | Registry V2 HTTP, used only here |
| `RegistryClientsConfiguration` | Adapter-only Registry client beans |

Integrity hashing, Git clone, and instantiate live **outside** this package.

## Configuration

This adapter needs Registry in addition to the lasting validator properties (`blueprint.validator.*` and `odm.product-plane.policy-service.*` in [Configuration](../../../../../../../../../../docs/setup/configuration.md)).

```yaml
odm:
  product-plane:
    registry-service:
      active: true
      address: http://localhost:8086
```

| Property | Description |
|----------|-------------|
| `odm.product-plane.registry-service.active` | If `true`, enable the Registry client used to reconstruct publication metadata |
| `odm.product-plane.registry-service.address` | Base URL of Registry V2 |

The Policy engine/policy created by this package is bound to **`DATA_PRODUCT_VERSION_CREATION`**. After removal, register on `DATA_PRODUCT_VERSION_PUBLICATION_REQUESTED` instead.

Enable the Blueprint validator only when Policy is active, Registry’s Policy V1 bridge is on (`policy-service.version: 1` on Registry), and this Registry address is set.

## Allowed / forbidden

**This package CAN depend on core.** It may import the integrity factory/use case, Git/validator configuration (`blueprint.validator.*`), shared exceptions, and `RestUtils`.

**Core MUST NOT depend on this package.**

- No package outside `org.opendatamesh.platform.pp.blueprint.old` may import `old`
- No hashing, Git clone, or instantiate logic lives here
- Do not persist reconstructed events

## Removal

When Policy V2 exists:

1. Delete this tree (`org.opendatamesh.platform.pp.blueprint.old`)
2. Add a thin lasting controller on `POST /api/v1/up/validator/evaluate-policy` that maps Policy V2 evaluate payloads to `EvaluateProtectedResourcesIntegrity`
3. Register the Policy engine/policy on `DATA_PRODUCT_VERSION_PUBLICATION_REQUESTED` instead of `DATA_PRODUCT_VERSION_CREATION`
4. Keep the Builder’s **Validate** working: it relies on `gitSnapshot`, which publication events do not carry
5. Drop `odm.product-plane.registry-service.*`
