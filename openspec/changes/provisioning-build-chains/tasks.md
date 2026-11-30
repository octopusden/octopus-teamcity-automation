Each numbered group is one small commit, reviewed before it is committed. A group leaves the build
green and changes behaviour only as far as its title says. Unit tests and ktlint run locally;
integration tests and `ft` cases are added in the same group and run on TeamCity after push.

## 1. OpenSpec only

- [x] 1.1 Archive `teamcity-connection-from-service-config` and add this change

## 2. `core`: fixed project id

- [ ] 2.1 `BuildChainRequest.projectId`, passed as `id` to the create-project call; TeamCity generates it
      when null. Integration test

## 3. `core`: branch spec

- [ ] 3.1 `BuildChainConfig.defaultBranchSpec` (`+:<default>`) and `BuildChainRequest.branchSpec`, set on
      every created VCS root. Unit test of the VCS root properties, integration test

## 4. `core`: extra stages

- [ ] 4.1 `ExtraStage` on `BuildChainRequest` (names checked), stages built after Compile with
      dependencies, checkout and `%dep.%` parameters, `BuildChainResult.extraStageBuildTypeIds`
- [ ] 4.2 Missing stage template fails before anything is created. Unit and integration tests

## 5. Service: chain identity and fixed id

- [ ] 5.1 Request: required `componentId` and `provisioningConfiguration`; `.release-line` 3.0
- [ ] 5.2 Server builds the fixed project id and rejects a `minorVersion` that cannot map one-to-one;
      existing tests and `ft` pass the new fields

## 6. Service: branch spec and extra stages

- [ ] 6.1 Request `branchSpec` and `extraStages`, `build-chains.default-branch-spec`, passed to `core`;
      `BuildChainDTO.extraStageBuildTypeIds`. `ft` case for extra stages

## 7. teamcity-client (other repository)

- [ ] 7.1 Project `description` field and a call to set it; release, then bump the version here

## 8. Service: marker

- [ ] 8.1 Marker written from `onProjectCreated`, rewritten with `state=complete` last; parser. `ft` checks
      the description

## 9. Service: create only when nothing is there

- [ ] 9.1 `ConflictReason` on `ErrorResponse` and `AlreadyExistsException`, through the client decoder
- [ ] 9.2 Project at the fixed id → `409 FIXED_ID_TAKEN`; older-chain search → `409 OLDER_CHAIN`. `ft`
      cases: retry, older chain

## 10. Service: state read

- [ ] 10.1 `BuildChainStateDTO`, `GET /rest/api/1/build-chains/{componentId}/{minorVersion}`, client
      method. `ft` cases: complete, incomplete, other parent, older chain

## 11. Service: authentication

- [ ] 11.1 Resource server with CRS's security library, `CREATE_BUILD_CHAINS`, health open; `401`/`403`
- [ ] 11.2 Client sends a bearer token (log level `BASIC`); `ft` signs its own tokens

## 12. Service: allow-lists

- [ ] 12.1 `allowed-parent-projects` and `allowed-templates`, checked before CRS or TeamCity. `ft` cases

## 13. Docs

- [ ] 13.1 README and `application-dev.yml`: authentication, new fields, state read, `409` reasons, settings

## 14. Outside this repo

- [ ] 14.1 service-config: issuer, role mapping, allow-lists (empty), default branch spec per environment
- [ ] 14.2 Keycloak: role for the provisioning service's account
- [ ] 14.3 ADR-025 (octopus-components-registry-service#562): marker written right after the create call,
      the automation service builds the fixed id, the provisioning service judges a found project from the
      state read
