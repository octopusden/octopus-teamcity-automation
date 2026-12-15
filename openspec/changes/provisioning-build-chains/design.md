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

**Non-Goals:** repairing, adopting, moving or deleting chains; CLI options (left to the change that retires
`CreateCd`); ADR-026 decisions 4 and 5; checking `componentId` against CRS.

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

### 2. Marker in project parameters

```
octopus.provisioning.componentId, octopus.provisioning.minorVersion, octopus.provisioning.parentProjectId,
octopus.provisioning.configuration, octopus.provisioning.state (incomplete | complete)
```

- Set on the project from `BuildChainCreator`'s existing `onProjectCreated` callback, before anything else is
  created. TeamCity cannot take it in the create call; the fixed id covers the gap, because a project
  at that id is ours by construction.
- Only `octopus.provisioning.state` is set to `complete`, as the last action of the create.
- Only the project's own values count, not inherited ones. A missing identity parameter, or a state other than
  `complete`, means incomplete.
- Set through the existing teamcity-client parameter call. Project admins can still edit the parameters: this
  is less exposed than the description, which is free text, but not tamper-proof.
- `provisioningConfiguration` is an opaque string from the caller, for example `solution@3`. The service
  only stores it and returns it; the provisioning service compares it with its catalogue. It may not be
  blank or contain whitespace.

### 3. Create only when nothing is there; the caller judges what it finds

Before writing, the service reads the project at the fixed id; only if there is none, it searches for
an older chain (own `COMPONENT_NAME` = `component` and `PROJECT_VERSION` = `minorVersion`). A project under
the parent named just `<component>` is also an older chain when its own `PROJECT_VERSION` is missing, is not
a valid minor version, or equals `minorVersion`; another valid version is another version line.

| Found | Answer |
|---|---|
| nothing | create, `201` |
| a project at the fixed id | `409 ALREADY_EXISTS`, reason `FIXED_ID_TAKEN`, its id |
| an older chain | `409 ALREADY_EXISTS`, reason `OLDER_CHAIN`, its id |
| a sibling named just `<component>` as above | `409 ALREADY_EXISTS`, reason `OLDER_CHAIN`, its id |
| a sibling named `<component> <minorVersion>` | `409 ALREADY_EXISTS`, no reason, its id |

The create does not decide whether a project at the fixed id is "done" or a conflict. The provisioning
service reads the state first (ADR-025: read, then write), and compares the parent and marker itself,
as it already does for repositories. That keeps one rule here: create only when nothing is there.

A failure halfway still answers `502 PARTIALLY_CREATED`; the project stays `incomplete` for an operator.

### 4. State read

`GET /rest/api/1/build-chains/{componentId}/{minorVersion}?component=<name>&parentProjectId=<id>` answers:

```json
{ "projectId": "C_..._1_2", "state": "ABSENT | INCOMPLETE | COMPLETE",
  "parentProjectId": "...", "marker": { "componentId": "...", "minorVersion": "...",
  "parentProjectId": "...", "provisioningConfiguration": "solution@3" },
  "olderChains": [ { "projectId": "...", "parentProjectId": "..." } ] }
```

`parentProjectId` is the project's actual parent, so a moved project shows. `olderChains` is filled
only when the state is `ABSENT`. The `component` query parameter is needed for the older-chain search. The required `parentProjectId`
(letters, digits and `_`; a missing one is answered `400`) also lists a sibling named just `<component>` under that parent, by the same rule as the create.

### 5. Authentication and allow-lists

```yaml
octopus-security:
  roles:
    ROLE_TEAMCITY_AUTOMATION_PROVISIONER: [CREATE_BUILD_CHAINS]
build-chains:
  allowed-parent-projects: [ ... ]   # these projects and every project below them; empty allows nothing
  allowed-templates: [ ... ]         # for extra stages; BuildChainConfig templates always allowed
  default-branch-spec: "+:<default>"
```

Security is copied from components-registry-service (`WebSecurityConfig`, `AnonymousSecurityConfig`), so
both services are run and configured the same way (ADR-025 decision 1 says "as in CRS" for vcs-facade;
this service follows it too):

- `octopus-cloud-commons:octopus-security-common`, a Spring resource server whose JWT decoder checks the
  issuer `<auth-server.url>/realms/<auth-server.realm>`. `auth-server.*` is not per service: it is in the
  shared `application-*.yml`, which the config server merges with this service's config. The caller's
  roles come from Keycloak's userinfo endpoint (`UserInfoGrantedAuthoritiesConverter`) and are mapped to
  permissions through `octopus-security.roles`.
- One permission, `CREATE_BUILD_CHAINS`, for both endpoints, checked with method security.
- A parent is allowed when it is a listed project or lies anywhere below one, so a deployment that lets
  chains go under any project lists its root (e.g. `RDDepartment`) and new projects need no config change.
  ADR-025 only asks for a per-environment list; subtrees are this design's reading. It costs one TeamCity
  read per listed root (`affectedProject` locator), made only when the parent is not listed itself.
- No or invalid token: `401`. No permission, or a parent or template not allowed: `403`, checked before
  CRS or TeamCity is called. Both as the service's `ErrorResponse`. Health stays open.
- `UserInfoFailureTranslatingConverter` wraps the userinfo converter so a failing userinfo call is a `401`,
  not a `500`. The same fix could later move to cloud-commons, together with a hook that lets services extend
  the shared filter chain instead of copying it.
- The service needs Keycloak at startup (OIDC discovery) and calls its userinfo endpoint per request.
- `auth-server.disabled=true` loads a permissive filter chain with method security still on, as CRS
  does; `ft` and local dev use it with `ROLE_ANONYMOUS` mapped to `CREATE_BUILD_CHAINS`. So `401` and
  `403` are covered by unit tests only, never end to end.
- To check when the Keycloak role is set up (task 15.2): that Keycloak's userinfo answer for the
  provisioning service's client-credentials token carries its roles. If it does not, every call gets `403`.

### 6. Extra stages anywhere in one straight line, built in `core`

This extends ADR-026 decision 2, which inserts stages only between Compile and the next stage. The ADR
is not changed; this design is the reference for the extension.

```json
"stageOrder": ["COMPILE", "Deploy to QA [Manual]", "UAT", "RC", "Deploy to Staging [Manual]", "RELEASE"],
"extraStages": [
  { "name": "Deploy to QA [Manual]", "template": "<id>", "checkout": "COMPILE",
    "parametersFrom": { "COMPILE": ["DISTRIBUTION_ARTIFACTS_COORDINATES", "BUILD_VERSION"] } },
  { "name": "UAT" },
  { "name": "Deploy to Staging [Manual]", "template": "<id>",
    "parametersFrom": { "RC": ["BUILD_VERSION"] } }
]
```

```
Compile → Deploy to QA → UAT → RC → Deploy to Staging → Release
                               └→ Checklist
```

- **`stageOrder` is the whole line.** `COMPILE`, `RC` and `RELEASE` are the built-in stages; every other
  entry names an extra stage, and `RELEASE` is last. Each entry depends on the entry before it. Checklist is not in the line:
  it still branches off RC, and nothing depends on it.
- **Without `stageOrder`** the extra stages go right after Compile in list order (ADR-026's shape), so
  a caller that only needs that sends no order.
- **No RC for this component:** `RC` is skipped, and the entries after it follow the entry before it.
  The provisioning catalogue is ours, so a kind of component that never gets an RC simply does not put
  stages around it.
- **Stages are created in line order** and numbered with the rest, so the numbers read top-down. RC is
  followed by Checklist in the numbering, as today.
- **Stages before Compile** are allowed (`["License Check", "COMPILE", "RC", "RELEASE"]`). The first
  stage has no dependency and Compile depends on the last stage before it. Compile keeps `[1.0]` in every case (its build
  type id is derived from the name); stages before it are `[0.1]`, `[0.2]`, ... and the rest continue `[2.0]`, `[3.0]`, ...
  Side effect: Compile's VCS trigger now runs the stages before it first, so they delay every build.
- **`parametersFrom`** maps a built-in stage (`COMPILE` or `RC`) to parameter names; each is set
  on the stage as `%dep.<that stage's id>.<name>%`. The source must come earlier in the line, so it is
  upstream through the snapshot dependencies, and must exist for this component (asking for `RC` values
  when there is no RC is an error).
- **No `template`:** an empty build configuration. **`checkout`** is `NONE` (default) or `COMPILE` (Compile's
  VCS roots, rules and order).
- **A stage that needs another repository** (for example a deployment repository) gets it from its
  template, which brings its own VCS root, or from a build step that clones it. The service creates no
  roots for stages, and the chain's branch spec applies only to the roots it creates for the component,
  never to a root a template brings.
- **Stages after Release are rejected (`400`)** until they can take an artifact dependency on an existing
  Release. With a snapshot dependency, running such a stage by hand (or by a trigger from its template)
  after a new commit would queue a new Release of that commit. teamcity-client cannot create artifact
  dependencies yet (noted with group 7).
- **Checked before anything is created.** The shape is checked by `BuildChainRequest` itself, like its
  other fields (`IllegalArgumentException`, which the service answers `400`):
  - extra stage names not blank, trimmed, unique, and not `COMPILE`, `RC` or `RELEASE`;
  - `stageOrder` has `COMPILE`, `RC` and `RELEASE` once each with `COMPILE` before `RC`, `RC` before `RELEASE`, `RELEASE` last, and every
    extra stage exactly once, nothing else;
  - every `parametersFrom` source is earlier in the line.

  What needs TeamCity or the component is checked by the creator (`BuildChainException`, answered `422`):
  - a `parametersFrom` source of `RC` exists for this component;
  - every template exists in TeamCity.
- **Release's direct dependency** becomes the last entry before it, which can be an extra stage. Release
  reads its values from Compile, which stays upstream; the Release template is checked for anything it
  reads from its direct dependency.

Alternatives considered:
- An anchor per stage (`after: COMPILE | RC | RELEASE`), with list order inside a gap. Smaller, but the
  line is spread over the stages; the whole line in one list was preferred.
- `after: <any stage name>`. Same chains as list order, plus name resolution and cycle checks.
- `dependsOn` per stage (a graph with branches). This is the "chain language" ADR-026 warns about; the
  chain stays one straight line for now.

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
