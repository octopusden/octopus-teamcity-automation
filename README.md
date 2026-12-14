# octopus-teamcity-automation

TeamCity automation for octopus components, in three forms over one implementation:

| Module | What it is |
|---|---|
| `core` | The `octopus-teamcity-automation-core` library: build chains, VCS root replacement, parameters, metarunners, agent requirements, GitHub commit statuses |
| `cli` | The `octopus-teamcity-automation` command line tool and its metarunners |
| `server` | `teamcity-automation-service`, a REST service over `core`, shipped as a docker image |
| `common`, `client` | The service's DTOs and Feign client, for services that call it |
| `ft` | Functional tests of the service image |

## The Report Export Tool in CSV Format

Run the Command:
```bash
java -jar octopus-teamcity-automation.jar \
  --url=https://your-teamcity-server.com \
  --user=your-username \
  --password=your-password \
  get-build-agent-req \
  --file=/path/to/output/report.csv
```
### Command Arguments:

- `-url` - URL of the TeamCity server (e.g., https://teamcity.example.com)
- `--user` - TeamCity username
- `--password` - TeamCity password
- `get-build-agent-req` - Command to export build agent requirements
- `--file` - Path to the output CSV file
- `--archived` - Optional flag to archive the report after generation(default: false)

### CSV Output Format:
The generated file (report.csv) will contain the following columns:

| Project ID|Project Name | Build Type ID | Build Type Name | Agent Requirement Type | Agent Requirement Name | Agent Requirement Value |
|---|---|---|------------------|---|---|---|

## Using the octopus-teamcity-automation-core library

Every CLI command is a thin adapter over the `octopus-teamcity-automation-core` library, which does the same
work without the CLI: build chains, VCS root replacement, parameter updates, metarunner uploads, agent
requirement reports and GitHub commit statuses. Its API, the build-chain template contract and the
failure semantics are in [core/README.md](core/README.md).

Coordinates: `org.octopusden.octopus.automation.teamcity:octopus-teamcity-automation-core:<version>`. It is
published to GitHub Packages, not Maven Central, and GitHub Packages authenticates every read, so you
need a GitHub token with the `read:packages` scope.

```kotlin
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/octopusden/octopus-maven-packages")
        credentials {
            username = System.getenv("GITHUB_PACKAGES_USERNAME")
            password = System.getenv("GITHUB_PACKAGES_TOKEN") // read:packages
        }
    }
}

dependencies {
    implementation("org.octopusden.octopus.automation.teamcity:octopus-teamcity-automation-core:<version>")
}
```

## teamcity-automation-service

The service creates a component's TeamCity build chain, the same chain the `create-build-chain`
command creates, through `core`; it only adds the HTTP contract, a check that nothing exists yet,
and an account of what exists after a failure.

### API

`POST /rest/api/1/build-chains`

```json
{
  "parentProjectId": "RDDepartment_Example",
  "component": "example-component",
  "minorVersion": "1.0",
  "componentId": "123e4567-e89b-12d3-a456-426614174000",
  "provisioningConfiguration": "solution@3",
  "createChecklist": true,
  "createRcForce": false,
  "branchSpec": "+:refs/heads/main",
  "extraStages": [
    {
      "name": "Deploy",
      "template": "DeployTemplate",
      "checkout": "COMPILE",
      "parametersFrom": { "COMPILE": ["BUILD_VERSION"] }
    }
  ],
  "stageOrder": ["COMPILE", "RC", "Deploy", "RELEASE"]
}
```

| Field | Meaning |
|---|---|
| `parentProjectId`, `component`, `minorVersion` | Required. `minorVersion` may contain only letters, digits and `.` |
| `componentId` | Required UUID of the component. With `minorVersion` it fixes the chain's project id (see below) |
| `provisioningConfiguration` | Required opaque string such as `solution@3`, without whitespace. The service stores it in a project parameter and returns it from the state read; it never interprets it |
| `createChecklist`, `createRcForce` | As in the `create-build-chain` command |
| `branchSpec` | Branch spec of every VCS root; `build-chains.default-branch-spec` when absent |
| `extraStages` | Build configurations created after Compile, or before it when `stageOrder` says so. `name` is required; `template` is a TeamCity template (the stage is empty without one); `checkout` is `COMPILE` (the stage gets Compile's VCS roots) or `NONE` (the default); `parametersFrom` maps `COMPILE` or `RC` to parameter names (letters, digits, `.`, `_` and `-`) that are set on the stage to that stage's value |
| `stageOrder` | The whole line: `COMPILE`, `RC`, `RELEASE` and every extra stage name, each once, `COMPILE` before `RC`, `RELEASE` last (a stage before `COMPILE` is numbered `[0.1]`, `[0.2]`, ... and Compile keeps `[1.0]`; a stage after `RELEASE` is rejected until it can take an artifact dependency on an existing Release). Without it the extra stages follow Compile in list order |

The project is named `<component> <minorVersion>`, because sibling project names are unique in TeamCity.
The chain's project id is fixed by the request: `C_<componentId without hyphens>_<minorVersion with . replaced by _>`,
for the request above `C_123e4567e89b12d3a456426614174000_1_0`. Calling twice for the same component and
minor version can therefore never create two chains.

The request names no server and no account. The service creates the chain on the TeamCity server in
its configuration, as the TeamCity account in its configuration, and reads components from the
Components Registry in its configuration. The account's password is never logged or returned.

`teamcity` and `componentsRegistryUrl` are no longer accepted. A request that contains either one, with any
value, is rejected with 400 `VALIDATION` and nothing is called on TeamCity or Components Registry. The
message names the field without its value, so callers must drop it.

`201 Created` returns the ids of what was created; the RC and checklist ids are `null` when they were
not created, and `extraStageBuildTypeIds` lists the extra stages in chain order. TeamCity derives every
id from the project id and the configuration's numbered name, so treat them as opaque:

```json
{
  "projectId": "C_123e4567e89b12d3a456426614174000_1_0",
  "compileBuildTypeId": "C_123e4567e89b12d3a456426614174000_1_0_10CompileUtAuto",
  "rcBuildTypeId": "C_123e4567e89b12d3a456426614174000_1_0_20ReleaseCandidateManual",
  "checklistBuildTypeId": "C_123e4567e89b12d3a456426614174000_1_0_30ReleaseChecklistValidationManual",
  "releaseBuildTypeId": "C_123e4567e89b12d3a456426614174000_1_0_40ReleaseManual",
  "extraStageBuildTypeIds": ["C_123e4567e89b12d3a456426614174000_1_0_50Deploy"]
}
```

The chain's project carries five parameters: `octopus.provisioning.componentId`,
`octopus.provisioning.minorVersion`, `octopus.provisioning.parentProjectId`,
`octopus.provisioning.configuration` and `octopus.provisioning.state` (`incomplete` or `complete`). They are
all written first with the state `incomplete`, and the state is set to `complete` when creation has
finished, so a chain created by the service can be recognised by them, and a half-made one can be told from
a finished one. Only the project's own values count, not ones inherited from a parent. Project admins can
still edit the parameters, so this is less exposed than the description was, but not tamper-proof.

`GET /rest/api/1/build-chains/{componentId}/{minorVersion}?component=<name>[&parentProjectId=<id>]` reports what TeamCity
holds for a chain without changing anything:

```json
{
  "projectId": "C_123e4567e89b12d3a456426614174000_1_0",
  "state": "COMPLETE",
  "parentProjectId": "RDDepartment_Example",
  "marker": {
    "componentId": "123e4567-e89b-12d3-a456-426614174000",
    "minorVersion": "1.0",
    "parentProjectId": "RDDepartment_Example",
    "provisioningConfiguration": "solution@3"
  },
  "olderChains": []
}
```

`state` is `ABSENT` (nothing at the fixed id), `INCOMPLETE` (a project exists whose marker says it was not
finished) or `COMPLETE`. `parentProjectId` is the project's actual parent and `marker` is what its
own parameters say, `null` when one of the four identity parameters is missing; both are set only when a
project exists. `olderChains` is filled only for `ABSENT`: projects made before chains had fixed ids
whose own parameters name the same `component` and `minorVersion`, each with its `projectId` and
`parentProjectId`.

A client reads a `state` or a `reason` it does not know, sent by a newer server, as `UNKNOWN`.

The optional query parameter `parentProjectId` (letters, digits and `_`, otherwise `400`) adds to
`olderChains`, for `ABSENT`, a project under that parent named just `<component>` that would block a create:
its own `PROJECT_VERSION` is missing, is not a valid minor version, or equals `minorVersion`.

### Authentication

Both endpoints need a Keycloak bearer token with the `CREATE_BUILD_CHAINS` permission, the same scheme
as components-registry-service. Roles are read from the Keycloak userinfo endpoint and mapped to
permissions by `octopus-security.roles`; by default `ROLE_TEAMCITY_AUTOMATION_PROVISIONER` grants
`CREATE_BUILD_CHAINS`. `auth-server.url` and `auth-server.realm` come from the shared config. A missing or
invalid token is answered with 401 `UNAUTHORIZED`, a token without the permission with 403 `FORBIDDEN`.
A failing userinfo call (rejected token, outage, timeout) is answered with 401 too, not 500.
The health endpoints stay anonymous.

`auth-server.disabled: true` lets requests in without a token, as the anonymous user; the permission is
still checked, so `ROLE_ANONYMOUS` must be mapped to `CREATE_BUILD_CHAINS` (the dev and ft configs do).
It is for dev and ft only and must never be set in production.

The `client` module's `TeamcityAutomationServiceClientParametersProvider.getBearerToken()` supplies the
token; it is called on every request, so it can return a refreshed one.

Errors carry `errorCode` and `errorMessage`:

| Status | `errorCode` | When |
|---|---|---|
| 400 | `VALIDATION` | A field is missing, blank or has surrounding whitespace; `provisioningConfiguration` contains whitespace; `minorVersion` has characters other than letters, digits and `.`; `component` contains `,`, `(`, `)` or `:` (also on the state read); the extra stages or `stageOrder` are malformed |
| 401 | `UNAUTHORIZED` | No token, or an invalid one |
| 403 | `FORBIDDEN` | The token lacks `CREATE_BUILD_CHAINS`; the parent project is not under `build-chains.allowed-parent-projects`; an extra stage's template is not allowed; or the service's TeamCity account lacks a permission under the parent project (the message names the project) |
| 404 | `NOT_FOUND` | The parent project, the component or its version does not exist |
| 409 | `ALREADY_EXISTS` | `projectId` names the project in the way. With `reason` `FIXED_ID_TAKEN` a project exists at the chain's fixed id; with `OLDER_CHAIN` a chain made before ids were fixed has the same component and minor version, or a project under the parent is named just `<component>` and has no usable own `PROJECT_VERSION` (missing, not a minor version) or the same one. Without a `reason`, a project named `<component> <minorVersion>` already exists under the parent. Nothing is changed |
| 422 | `UNSUPPORTED_COMPONENT` | The build system or the VCS roots cannot be turned into a chain; an extra stage's template does not exist; or an extra stage takes `RC` values from a component that has no RC |
| 502 | `PARTIALLY_CREATED` | Creation failed after the project was created; `projectId` and `buildTypeIds` name what exists. Delete the project before trying again |
| 409 | `ALREADY_EXISTS` | Another request created the same project while this one ran; `projectId` names it and this request created nothing |
| 502 | `UPSTREAM_ERROR` | TeamCity or the Components Registry failed, rejected the request or is not reachable. This includes TeamCity rejecting the service's own account (401): the caller cannot fix that |

Everything before the project is created (the account, parent, existing project, component,
build system, VCS roots) is checked first, so a 4xx never leaves anything in TeamCity.

The `client` module is a Feign client for this API that rethrows these errors as typed exceptions.

### Configuration

The service starts only when the first four properties are set; a blank one stops the startup with an error
that names it.

| Property | Meaning |
|---|---|
| `teamcity.url` | Base URL of the TeamCity server (http or https, no user info) |
| `teamcity.username` | The TeamCity account the service creates chains as |
| `teamcity.password` | Its password |
| `components-registry.url` | Base URL of the Components Registry |
| `build-chains.allowed-parent-projects` | TeamCity projects chains may be created under, and every project below them. Empty allows none, so list a root such as the department root to allow any project under it |
| `build-chains.allowed-templates` | Templates extra stages may use, besides the service's own chain templates. Empty allows only those |
| `build-chains.default-branch-spec` | Branch spec of requests that have none; `+:<default>` when unset |

The URLs come from the config server; the account comes from Vault. Environment variables work too, for
example `TEAMCITY_URL` and `COMPONENTSREGISTRY_URL`.

In Vault the keys are `teamcity.username` and `teamcity.password`.

The last three properties are optional, except that nothing is allowed until
`build-chains.allowed-parent-projects` is set. `auth-server.url`, `auth-server.realm` and
`octopus-security.roles` are described under Authentication. The reasons for these settings are in
[the design](openspec/changes/provisioning-build-chains/design.md).

### Health

| Endpoint | Contains |
|---|---|
| `/actuator/health/readiness/teamcity` | TeamCity only: `UP` when `GET /app/rest/server` answers 2xx to the service's account within about 5 seconds, `DOWN` on a 401, a 5xx, a timeout or a refused connection |
| `/actuator/health/readiness` | the readiness state and TeamCity |
| `/actuator/health` | every check, TeamCity included |
| `/actuator/health/liveness` | the liveness state only: a TeamCity outage must not restart the service |

Responses carry the status only, never the URL, the account or the error; the cause is logged at `WARN`.

### Run locally

The `dev` profile runs without the config server, and `SPRING_CONFIG_ADDITIONAL_LOCATION=server/dev/` is
required with it: `server/dev/application-dev.yml` holds `auth-server.disabled: true`, the anonymous role
mapping and the allowed parent project. Without it the service needs a Keycloak. The file also exposes the
actuator endpoints and debug logging.

```bash
SPRING_PROFILES_ACTIVE=dev SPRING_CONFIG_ADDITIONAL_LOCATION=server/dev/ \
  ./gradlew :teamcity-automation-service:bootRun
```

In IntelliJ, set *Active profiles* to `dev` and the environment variable on the Spring Boot run
configuration. The API is then on `http://localhost:8080` with Swagger UI at the root.

### Functional tests

`ft` runs the service image against TeamCity 2022 and 2026 and the Components Registry, on Docker
(the default) or in an OKD namespace. The service works with one TeamCity, so it runs once per TeamCity
version, plus a third instance with a wrong password to check that its health is `DOWN`. `test` runs it too, after the `:core` and `:cli` integration
tests have taken their own servers down, so `./gradlew build test` covers everything and
`-x test` leaves it out:

```bash
./gradlew :ft:ft
```

```bash
./gradlew :ft:ft -Ptest.platform=okd -Pokd.project=<namespace> -Pokd.cluster-domain=<apps domain>
```

The same values can come from `TEST_PLATFORM`, `OKD_PROJECT` and `OKD_CLUSTER_DOMAIN`. On OKD the
pods are created from `okd/*.yaml` with the `oc` CLI, which must be logged in, and the service
image is pushed to `OCTOPUS_GITHUB_DOCKER_REGISTRY` first so the namespace can pull it. Set
`DOCKER_REGISTRY` to pull the TeamCity and registry images through a mirror.
