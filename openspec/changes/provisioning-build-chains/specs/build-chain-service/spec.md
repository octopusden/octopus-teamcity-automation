## MODIFIED Requirements

### Requirement: Servers and account come from configuration

The service SHALL create the chain on the TeamCity server set in
`teamcity.url`, as the account in `teamcity.username` and `teamcity.password`, and SHALL read components from
`components-registry.url`.
The request SHALL NOT be able to choose any of them.

#### Scenario: Request without connection fields

- **WHEN** an authorised caller posts `parentProjectId`, `component`, `componentId`, `minorVersion` and
  `provisioningConfiguration` only, for an allowed parent
- **THEN** the chain is created on the configured TeamCity server and the response is `201`

#### Scenario: Request still carrying the old fields

- **WHEN** a request contains `teamcity` or `componentsRegistryUrl`
- **THEN** the service answers `400` with code `VALIDATION`, naming the field and saying the service
  uses its own configured server and account
- **AND** nothing is created, and neither the response nor the log includes the field's value

## ADDED Requirements

### Requirement: Callers are authenticated and authorised

The build-chain endpoints SHALL need a valid Keycloak bearer token whose roles map to
`CREATE_BUILD_CHAINS` through `octopus-security.roles`. The parent project SHALL be on
`build-chains.allowed-parent-projects` or lie below a project listed there, and every extra-stage
template on `build-chains.allowed-templates` or among the service's `BuildChainConfig` templates. An
empty list SHALL allow nothing. These checks SHALL run before CRS is called and before anything is
created in TeamCity. Health endpoints SHALL stay open. The caller's roles SHALL
be read from Keycloak's userinfo endpoint, as components-registry-service does.

#### Scenario: No token

- **WHEN** a request has no bearer token, or an invalid one
- **THEN** the service answers `401` with code `UNAUTHORIZED`

#### Scenario: Userinfo unavailable

- **WHEN** Keycloak's userinfo endpoint rejects the token, fails or times out
- **THEN** the service answers `401` with code `UNAUTHORIZED`, not `500`

#### Scenario: No permission

- **WHEN** the token's roles do not map to `CREATE_BUILD_CHAINS`
- **THEN** the service answers `403` with code `FORBIDDEN` and nothing is created

#### Scenario: Parent below a listed project

- **WHEN** `RDDepartment` is listed and the parent is a project anywhere below it
- **THEN** the parent is allowed

#### Scenario: Parent or template not allowed

- **WHEN** the parent is neither listed nor below a listed project, or an extra stage's template is not on
  its list
- **THEN** the service answers `403` with code `FORBIDDEN` naming it, and nothing is created

### Requirement: A chain has a fixed project id

A create request SHALL carry `componentId` (a UUID) and `provisioningConfiguration`, an opaque string
that is not blank and has no whitespace.
The project SHALL be created with the id
`C_<componentId without hyphens>_<minorVersion with "." replaced by "_">` and the name `<component> <minorVersion>`, so that a second version line of a component fits under the
same parent (sibling project names are unique in TeamCity). A
`minorVersion` with any character other than a letter, digit or `.` SHALL be rejected with `400`.

#### Scenario: Fixed id

- **WHEN** a chain is created for `componentId` `3f1c2a9e-4b7d-4c0e-9a1b-2c3d4e5f6a7b` and `minorVersion` `1.2`
- **THEN** its project id is `C_3f1c2a9e4b7d4c0e9a1b2c3d4e5f6a7b_1_2`

#### Scenario: Version line that cannot map one-to-one

- **WHEN** `minorVersion` is `1_2`
- **THEN** the service answers `400` with code `VALIDATION` and nothing is created

#### Scenario: Component that would break a TeamCity locator

- **WHEN** `component` contains `,`, `(`, `)` or `:`, in a create or in a state read
- **THEN** the service answers `400` with code `VALIDATION` and calls neither TeamCity nor the components registry

### Requirement: The project records who it was created for and whether it is finished

Right after the project is created, before anything else, the service SHALL set the project
parameters `octopus.provisioning.componentId`, `octopus.provisioning.minorVersion`,
`octopus.provisioning.parentProjectId` and `octopus.provisioning.configuration` to the request's values and
`octopus.provisioning.state` to `incomplete`, and as the last action of the create SHALL set
`octopus.provisioning.state` to `complete`. Project admins can edit these parameters, so they are not
tamper-proof.

#### Scenario: Successful create

- **WHEN** a create succeeds
- **THEN** the project's parameters hold the request's identity and `octopus.provisioning.state` is `complete`

#### Scenario: Failure halfway

- **WHEN** the create fails after the project exists
- **THEN** the service answers `502` with code `PARTIALLY_CREATED`, and `octopus.provisioning.state` is
  `incomplete`

### Requirement: A chain is created only when nothing is there

Before writing, the service SHALL read the project at the fixed id and, when there is none, search for
an older chain: a project whose own `COMPONENT_NAME` is `component` and own `PROJECT_VERSION` is
`minorVersion`. It SHALL also treat as an older chain a project under the request's parent named just
`component` whose own `PROJECT_VERSION` is missing, is not a valid minor version, or equals `minorVersion`.
It SHALL create only when none exists, and SHALL never change, move or delete an
existing project.

#### Scenario: Project at the fixed id

- **WHEN** a project exists at the fixed id, complete or not, under any parent
- **THEN** the service answers `409` with code `ALREADY_EXISTS`, reason `FIXED_ID_TAKEN`, and its id
- **AND** nothing in TeamCity changes

#### Scenario: Older chain

- **WHEN** nothing is at the fixed id and an older chain matches
- **THEN** the service answers `409` with code `ALREADY_EXISTS`, reason `OLDER_CHAIN`, and its id, and
  nothing is created

#### Scenario: Sibling named after the component

- **WHEN** nothing is at the fixed id and a project under the parent is named just `component` with no own
  `PROJECT_VERSION`, an unusable one such as `1.0.x`, or `minorVersion`
- **THEN** the service answers `409` with code `ALREADY_EXISTS`, reason `OLDER_CHAIN`, and its id, and
  nothing is created

#### Scenario: Sibling of another version line

- **WHEN** a project under the parent is named just `component` with another valid own `PROJECT_VERSION`
- **THEN** the chain is created

### Requirement: The state of a chain can be read

`GET /rest/api/1/build-chains/{componentId}/{minorVersion}?component=<name>` SHALL answer, without
changing anything, the fixed project id, a `state` of `ABSENT`, `INCOMPLETE` or `COMPLETE`, and, when a
project exists, its actual parent and its marker. When the state is `ABSENT` it SHALL list the
older chains found, with their parents.

#### Scenario: Nothing created yet

- **WHEN** nothing is at the fixed id and no older chain matches
- **THEN** the answer is `200` with `state` `ABSENT` and an empty `olderChains`

#### Scenario: Older chain present

- **WHEN** nothing is at the fixed id and an older chain matches
- **THEN** `state` is `ABSENT` and `olderChains` lists it

#### Scenario: Sibling named after the component

- **WHEN** the state is `ABSENT` and the optional `parentProjectId` is given and a project under it is named
  just `component` and would block a create
- **THEN** `olderChains` lists it, once; without `parentProjectId` it is not looked for

#### Scenario: Invalid parent project id

- **WHEN** `parentProjectId` contains a character other than a letter, a digit or `_`
- **THEN** the answer is `400` with code `VALIDATION`

#### Scenario: Incomplete chain

- **WHEN** the project at the fixed id lacks one of the four identity parameters as its own value, or its own state is not `complete`
- **THEN** `state` is `INCOMPLETE`, with its parent and its marker if the identity parameters are present

#### Scenario: Complete chain under another parent

- **WHEN** a complete project at the fixed id was moved to another parent
- **THEN** `state` is `COMPLETE` and `parentProjectId` is the project's actual parent

#### Scenario: Value the client does not know

- **WHEN** a newer server sends a `state` or a conflict `reason` the client does not know
- **THEN** the client reads it as `UNKNOWN` and still decodes the answer or raises `AlreadyExistsException`

### Requirement: The request can shape the chain

A create request SHALL accept optional `extraStages`, `stageOrder` and `branchSpec` and pass them to
`core`. Before anything is created, a malformed stage list or order SHALL be answered `400`, and a
missing template or a missing RC for `parametersFrom` SHALL be answered `422`. Without
`branchSpec`, the service SHALL use `build-chains.default-branch-spec`, or the code default when that is
not set. The response SHALL include `extraStageBuildTypeIds`.

#### Scenario: Deployment default branch spec

- **WHEN** `build-chains.default-branch-spec` is `+:refs/heads/*` and the request has no `branchSpec`
- **THEN** every VCS root of the chain has `+:refs/heads/*`

#### Scenario: Request override

- **WHEN** the request has `branchSpec` `+:<default>`
- **THEN** every VCS root of the chain has `+:<default>`, whatever the deployment default
