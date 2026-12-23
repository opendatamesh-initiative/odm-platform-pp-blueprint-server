# Configuration

Properties commonly managed for the Blueprint Server.

Related: [Development](development.md) · [Deployment](deployment.md) · [Protected resources](../service/protected-resources.md)

## Database (Docker / Postgres profiles)

```bash
DB_JDBC_URL=jdbc:postgresql://localhost:5432/odm_blueprint
DB_USERNAME=your_username
DB_PASSWORD=your_password
```

The Docker image sets `PROFILES_ACTIVE=docker` by default (see `Dockerfile`).

## Notification service and observer identity

```yaml
odm:
  product-plane:
    notification-service:
      address: http://localhost:8001
      active: false

blueprint:
  observer:
    name: blueprint
    displayName: Blueprint
```

| Property | Description |
|----------|-------------|
| `odm.product-plane.notification-service.address` | Base URL of the ODM Platform Notification Server |
| `odm.product-plane.notification-service.active` | If `true`, real HTTP client + startup connectivity check; if `false`, in-process no-op client |
| `blueprint.observer.name` / `displayName` | Observer identity when subscribing |
| `server.baseUrl` | Public base URL of this service (observer callback base) |

Environment examples (relaxed binding):  
`ODM_PRODUCT_PLANE_NOTIFICATION_SERVICE_ADDRESS`, `ODM_PRODUCT_PLANE_NOTIFICATION_SERVICE_ACTIVE`.

## Protected-resources validator

Off by default. When `blueprint.validator.active` is `true`, the service registers a Policy engine/policy and evaluates protected paths on data-product version publication and on **Validate** in the Data Product Builder. See [Protected resources](../service/protected-resources.md).

```yaml
blueprint:
  validator:
    active: false
    evaluation-timeout-seconds: 120
    policy-engine:
      name: blueprint-service-validator
      display-name: Blueprint Service Validator
    policy:
      name: Blueprint Protected Resources Integrity
      blocking: true
    git:
      credentials:
        - provider-type: GITHUB
          auth-type: PAT
          token: your-git-token

odm:
  product-plane:
    policy-service:
      active: false
      address: http://localhost:8005
```

| Property | Description |
|----------|-------------|
| `blueprint.validator.active` | If `true`, register with Policy and evaluate protected resources |
| `blueprint.validator.evaluation-timeout-seconds` | Fail closed if evaluation (including clones) exceeds this |
| `blueprint.validator.policy.blocking` | Whether Policy treats a failed check as blocking publication |
| `blueprint.validator.git.credentials` | Service-level Git auth for policy-path clones (never taken from the event) |
| `odm.product-plane.policy-service.active` / `address` | Policy Server used to register the engine and receive evaluate calls |

Do not commit real Git tokens. Use environment overrides (relaxed binding), for example `BLUEPRINT_VALIDATOR_ACTIVE`.

### Registry (required while Policy is on V1)

While Policy is still on V1, the validator also needs the Registry: Policy V1 sends only the descriptor, so Blueprint reads the product's Git repository and tag from Registry before running the check. If `blueprint.validator.active` is `true` but the Registry client is not configured, every evaluation fails closed with `Registry not configured`, and a blocking policy blocks publication.

```yaml
odm:
  product-plane:
    registry-service:
      active: true
      address: http://localhost:8086
```

| Property | Description |
|----------|-------------|
| `odm.product-plane.registry-service.active` | Must be `true` when the validator is active |
| `odm.product-plane.registry-service.address` | Base URL of Registry V2; must not be blank |

Environment examples: `ODM_PRODUCTPLANE_REGISTRYSERVICE_ACTIVE`, `ODM_PRODUCTPLANE_REGISTRYSERVICE_ADDRESS`. Registry must also have its Policy V1 bridge on (`policy-service.version: 1`). See the [Policy V1 compatibility adapter](../../src/main/java/org/opendatamesh/platform/pp/blueprint/old/v1/README.md). This section goes away when that adapter is removed.

## Server port

- Default in root `application.yml`: **8080**
- `dev` / `localpostgres`: **8087**
- Override with `server.port` or `SERVER_PORT`

---

↑ Back to [docs index](../README.md)
