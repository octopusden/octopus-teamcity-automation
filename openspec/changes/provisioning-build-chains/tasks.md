Each numbered group is one small commit, reviewed before it is committed. A group leaves the build
green and changes behaviour only as far as its title says. Unit tests and ktlint run locally;
integration tests and `ft` cases are added in the same group and run on TeamCity after push.

## 1. OpenSpec only

- [x] 1.1 Archive `teamcity-connection-from-service-config` and add this change

## 2. `core`: fixed project id

- [x] 2.1 `BuildChainRequest.projectId`, passed as `id` to the create-project call; TeamCity generates it
      when null. Integration test

## 3. `core`: branch spec

- [x] 3.1 `BuildChainConfig.defaultBranchSpec` (`+:<default>`) and `BuildChainRequest.branchSpec`, set on
      every created VCS root. Unit test of the VCS root properties, integration test

## 4. `core`: extra stages in one straight line

- [x] 4.1 `ExtraStage` (`name`, `template`, `checkout`) and `stageOrder` on `BuildChainRequest`; the line
      built in order (RC skipped when not created), each entry depending on the one before, Checklist on
      RC; `BuildChainResult.extraStageBuildTypeIds`
- [x] 4.2 Checks before anything is created: names, `stageOrder` shape, templates exist. Unit and
      integration tests: stages before RC, between RC and Release, stage after Release rejected, no RC, no order given
- [x] 4.3 Check the Release template for values it reads from its direct dependency (now possibly an
      extra stage); note the result here. Result: `CDRelease` has no `%dep.%` reference in its
      parameters or steps, and no dependencies or triggers of its own; `BUILD_VERSION` and
      `BASE_CONFIGURATION_ID` come from Compile through the parameters the creator sets. Nothing to change

## 5. `core`: parameters from earlier stages

- [x] 5.1 `parametersFrom` (`COMPILE`, `RC`, `RELEASE` → names) set as `%dep.<stage id>.<name>%`; source must
      be earlier in the line and exist for this component. Unit and integration tests

## 6. Service: chain identity and fixed id

- [x] 6.1 Request: required `componentId` and `provisioningConfiguration` (opaque string, not blank, no
      whitespace); `.release-line` 3.0
- [x] 6.2 Server builds the fixed project id and rejects a `minorVersion` that cannot map one-to-one;
      existing tests and `ft` pass the new fields

## 7. Service: branch spec and extra stages

- [x] 7.1 Request `branchSpec`, `extraStages` and `stageOrder`, `build-chains.default-branch-spec`, passed
      to `core`; malformed stages `400`, missing template or RC `422`; `BuildChainDTO.extraStageBuildTypeIds`. `ft` case

## 8. teamcity-client (other repository)

- [x] 8.1 Project `description` field and a call to set it; release, then bump the version here.
      Alternative if the release would hold us up: make that one call from the service itself
- [ ] 8.2 Later, optional: artifact dependencies, so stages after Release can depend on Release's last
      successful build and never start a Release (design decision 6); lifts the rejection of stages after Release

## 9. Service: marker

- [x] 9.1 Marker written from `onProjectCreated`, rewritten with `state=complete` last; parser. `ft` checks
      the description

## 10. Service: create only when nothing is there

- [x] 10.1 `ConflictReason` on `ErrorResponse` and `AlreadyExistsException`, through the client decoder
- [x] 10.2 Project at the fixed id → `409 FIXED_ID_TAKEN`; older-chain search → `409 OLDER_CHAIN`. `ft`
      cases: retry, older chain

## 11. Service: state read

- [x] 11.1 `BuildChainStateDTO`, `GET /rest/api/1/build-chains/{componentId}/{minorVersion}`, client
      method. `ft` cases: complete, incomplete, other parent, older chain

## 12. Service: authentication

- [x] 12.1 Security copied from CRS (`octopus-security-common`, userinfo roles, `octopus-security.roles`),
      `CREATE_BUILD_CHAINS` on both endpoints, health open, JSON `401`/`403`; `auth-server.disabled` config for
      `ft` and dev
- [x] 12.2 Client sends a bearer token (log level `BASIC`); `ft` runs with `auth-server.disabled=true`

## 13. Service: allow-lists

- [x] 13.1 `allowed-parent-projects` and `allowed-templates`, checked before CRS or TeamCity. `ft` cases

## 14. Docs

- [x] 14.1 README and `application-dev.yml`: authentication, new fields, state read, `409` reasons, settings

## 15. Outside this repo

- [ ] 15.1 service-config: role mapping, allow-lists (empty), default branch spec per environment
- [ ] 15.2 Keycloak: role for the provisioning service's account; check its token's roles come back from
      userinfo
- [ ] 15.3 ADR-025 (octopus-components-registry-service#562): marker written right after the create call,
      the automation service builds the fixed id, the provisioning service judges a found project from the
      state read
- [ ] 15.4 Provisioning catalogue: `stageOrder` and `parametersFrom` in `buildChain`, passed through as they are
