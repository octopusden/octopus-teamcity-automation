## Why

The new `octopus-component-provisioning-service` will create a component's build chain through this
service ([ADR-025](https://github.com/octopusden/octopus-components-registry-service/blob/main/docs/registry/adr/025-component-provisioning.md),
decision 5). Today it cannot:

- **A chain cannot be found again.** TeamCity generates the project id, and nothing on the project says
  who created it or whether creation finished. After a crash the caller cannot tell its own half-built
  chain from somebody else's.
- **Older chains are not detected.** A chain created by `CreateCd` or the CLI for the same component and
  version line, under another parent, does not stop a second one.
- **Anyone who can reach the service can create chains** as its TeamCity account. That was accepted
  while there was no caller (`teamcity-connection-from-service-config`, decision 3).
- **The chain is not finished when created.** Solutions get Deploy to QA and UAT from a patch after
  `CreateCd`, and a deployment cannot choose to build every branch
  ([ADR-026](https://github.com/octopusden/octopus-components-registry-service/blob/main/docs/registry/adr/026-build-chain-customisations.md),
  decisions 2 and 3).

## What Changes

- **BREAKING: authentication.** The build-chain endpoints need a Keycloak bearer token with the
  `CREATE_BUILD_CHAINS` permission, mapped from roles through `octopus-security.roles` as in CRS. Health
  stays open.
- **Allow-lists** of parent projects and of extra-stage templates, per environment.
- **BREAKING: the request identifies the chain.** New required fields `componentId` (CRS UUID) and
  `provisioningConfiguration` (an opaque string such as `solution@3`, stored and returned). The project id is built from `componentId` and
  `minorVersion`, so one component and version line always land on one id.
- **Marker and completion flag** in the project description: who the chain was created for, and
  `state=complete` written last.
- **Create only when nothing is there.** A project at the fixed id, or an older chain with the same
  `COMPONENT_NAME` and `PROJECT_VERSION`, is a `409` naming it. Nothing is repaired, moved or deleted.
- **New state read** by component id and version line: absent, incomplete or complete, with the parent
  and the marker, and any older chain.
- **`extraStages` and `stageOrder`**: optional stages placed anywhere in the chain's straight line,
  before Release (also before Compile), with parameters taken from Compile or RC. Stages after Release are rejected for now. This extends ADR-026
  decision 2 (stages only after Compile); the ADR is not changed.
- **Branch spec**: a deployment default in `BuildChainConfig` (code default stays `+:<default>`), with a
  request override.
- Release line 3.0.

## Capabilities

### New Capabilities

- `build-chain-shape`: what `core` puts in a chain when asked: a fixed project id, extra stages, the
  branch spec.

### Modified Capabilities

- `build-chain-service`: authentication, allow-lists, chain identity, marker, the create rule and the
  state read.

## Impact

- **`core`:** `BuildChainRequest` gains `projectId`, `branchSpec`, `extraStages`, `stageOrder`; `BuildChainConfig`
  gains `defaultBranchSpec`; `BuildChainResult` gains `extraStageBuildTypeIds`. Callers using none of
  them get today's chain. The CLI is unchanged.
- **`common` / `client`:** new request fields, state DTO, `reason` on `ErrorResponse`, bearer token.
- **teamcity-client:** gains the project description (field and setter).
- **service-config / Keycloak:** issuer, role mapping, allow-lists, default branch spec; a client role
  for the provisioning service's account.
- **`ft`:** runs with `auth-server.disabled=true` (as CRS's functional tests do), and the new cases.
- **Unblocks** the provisioning service's build chain step, and retiring `CreateCd` and its patches.
