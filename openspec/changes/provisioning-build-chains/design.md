## Context

- `BuildChainServiceImpl` refuses a create when the parent already has a child with the component's
  name, and answers `502 PARTIALLY_CREATED` after a failure halfway.
- TeamCity generates the project id. `COMPONENT_NAME` and `PROJECT_VERSION` are set near the end of
  `BuildChainCreator`.
- The service has no inbound authentication.
- The classic Components Registry client returns the component's name as its id, not the CRS UUID.
- TeamCity's create-project body takes `id`, `name` and `parentProject`, not a description.

## Goals / Non-Goals

**Goals:** ADR-025 decision 5 and ADR-026 decisions 2 and 3, as the smallest change that lets the
provisioning service create a chain, find it again after a crash, and never duplicate it.

**Non-Goals:** repairing, adopting, moving or deleting chains; CLI options (IDP-774); ADR-026 decisions
4 and 5; checking `componentId` against CRS.

## Decisions

### 1. Fixed project id

```
C_<componentId without hyphens>_<minorVersion with "." replaced by "_">
C_3f1c2a9e4b7d4c0e9a1b2c3d4e5f6a7b_1_2
```

TeamCity ids are unique across the server and allow letters, digits and `_`. A `minorVersion` with
anything but letters, digits and `.` is a `400`, so the mapping stays one-to-one. The service builds
the id, so the TeamCity rules live in one place; the caller sends `componentId`. The id is set in the
create call, so two concurrent creates cannot both succeed.

`componentId` is trusted: only accounts with the permission can create, and a wrong one only puts the
chain at an id nothing else uses.

### 2. Marker in the project description

```
octopus-provisioning:v1 componentId=<uuid> minorVersion=<line> parentProjectId=<id> provisioningConfiguration=<id>@<version> state=incomplete
```

- Written from `BuildChainCreator`'s existing `onProjectCreated` callback, before anything else is
  created. TeamCity cannot take it in the create call; the fixed id covers the gap, because a project
  at that id is ours by construction.
- Rewritten with `state=complete` as the last action of the create.
- No marker, an unreadable one, or `state=incomplete` all mean incomplete.
- Set through a new teamcity-client call (`PUT /app/rest/projects/id:<id>/description`).

### 3. Create only when nothing is there; the caller judges what it finds

Before writing, the service reads the project at the fixed id; only if there is none, it searches for
an older chain (own `COMPONENT_NAME` = `component` and `PROJECT_VERSION` = `minorVersion`).

| Found | Answer |
|---|---|
| nothing | create, `201` |
| a project at the fixed id | `409 ALREADY_EXISTS`, reason `FIXED_ID_TAKEN`, its id |
| an older chain | `409 ALREADY_EXISTS`, reason `OLDER_CHAIN`, its id |
| a sibling with the component's name | `409 ALREADY_EXISTS`, as today |

The create does not decide whether a project at the fixed id is "done" or a conflict. The provisioning
service reads the state first (ADR-025: read, then write), and compares the parent and marker itself,
as it already does for repositories. That keeps one rule here: create only when nothing is there.

A failure halfway still answers `502 PARTIALLY_CREATED`; the project stays `incomplete` for an operator.

### 4. State read

`GET /rest/api/1/build-chains/{componentId}/{minorVersion}?component=<name>` answers:

```json
{ "projectId": "C_..._1_2", "state": "ABSENT | INCOMPLETE | COMPLETE",
  "parentProjectId": "...", "marker": { "componentId": "...", "minorVersion": "...",
  "parentProjectId": "...", "provisioningConfiguration": { "id": "solution", "version": 3 } },
  "olderChains": [ { "projectId": "...", "parentProjectId": "..." } ] }
```

`parentProjectId` is the project's actual parent, so a moved project shows. `olderChains` is filled
only when the state is `ABSENT`. The `component` query parameter is needed for the older-chain search.

### 5. Authentication and allow-lists

```yaml
spring.security.oauth2.resourceserver.jwt.issuer-uri: <keycloak realm>
octopus-security.roles:
  ROLE_TEAMCITY_AUTOMATION_PROVISIONER: [CREATE_BUILD_CHAINS]
build-chains:
  allowed-parent-projects: [ ... ]   # exact ids; empty allows nothing
  allowed-templates: [ ... ]         # for extra stages; BuildChainConfig templates always allowed
  default-branch-spec: "+:<default>"
```

- Same library and property shape as CRS. One permission for both endpoints.
- No or invalid token: `401`. No permission, or a parent or template not allowed: `403`, checked before
  CRS or TeamCity is called.
- `ft` configures a fixed public key instead of Keycloak and signs its own tokens.

### 6. Extra stages, built in `core`

```json
"extraStages": [
  { "name": "Deploy to QA [Manual]", "template": "<id>", "checkout": "COMPILE",
    "parametersFromCompile": ["DISTRIBUTION_ARTIFACTS_COORDINATES", "BUILD_VERSION"] },
  { "name": "UAT" }
]
```

- Created after Compile, numbered with the rest (`[2.0] Deploy to QA [Manual]`, `[3.0] UAT`, ...), each
  depending on the one before (the first on Compile). RC, or Release when there is no RC, depends on the
  last stage.
- No `template`: an empty build configuration. `checkout` is `NONE` (default) or `COMPILE` (Compile's VCS
  roots, rules and order). Each `parametersFromCompile` name is set to `%dep.<compile id>.<name>%`.
- Checked before anything is created: names not blank and unique; every template exists. A missing
  template would otherwise fail halfway.

### 7. Branch spec

`BuildChainConfig.defaultBranchSpec` (`+:<default>` unless set) is set on every VCS root the chain
creates; a request's `branchSpec` overrides it. The service sets the config value from
`build-chains.default-branch-spec`. The root's `branch` stays the registry's branch.

## Risks / Trade-offs

- A crash right after the project is created leaves it unmarked: reported `INCOMPLETE`, needs an
  operator, as every incomplete chain does.
- Older chains created later by hand, or of a renamed component, are not found (accepted by ADR-025).
- If TeamCity's project locator cannot filter by parameter value, the older-chain search reads every
  project with its parameters and filters in the service. One read per create.
- Breaking for every caller. There are no production callers; the release line moves to 3.0.

## Migration Plan

Release 3.0 with empty allow-lists, so nothing can be created. Give the provisioning service's account
the role and fill the allow-lists when ADR-025 phase 2 starts. Rollback: redeploy 2.x.
