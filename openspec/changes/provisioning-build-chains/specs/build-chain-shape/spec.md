## Purpose

Governs what `core`'s `BuildChainCreator` puts in a chain when the request asks for it: a fixed
project id, extra stages and the branch spec. A request that asks for none of them gets the same chain
as before.

## ADDED Requirements

### Requirement: The caller may fix the project id

`BuildChainRequest` SHALL accept an optional `projectId`. When set, the project SHALL be created with
that id; otherwise TeamCity SHALL generate it as before.

#### Scenario: Fixed id

- **WHEN** the request has `projectId` `C_abc_1_2`
- **THEN** the project is created with id `C_abc_1_2`

#### Scenario: No id

- **WHEN** the request has no `projectId`
- **THEN** TeamCity generates the project id, as today

### Requirement: Extra stages are inserted between Compile and the next stage

`BuildChainRequest` SHALL accept an ordered `extraStages` list: each with a `name`, and optionally a
`template`, `checkout` (`COMPILE` or `NONE`, default `NONE`) and `parametersFromCompile`. They SHALL be
created in order between Compile and the next stage, and `BuildChainResult.extraStageBuildTypeIds`
SHALL list their ids.

#### Scenario: Two stages with RC

- **WHEN** the component gets an RC and the request lists `Deploy to QA [Manual]` with a template and
  `checkout: COMPILE`, then `UAT`
- **THEN** the chain is `[1.0] Compile & UT [AUTO]` → `[2.0] Deploy to QA [Manual]` → `[3.0] UAT` →
  `[4.0] Release Candidate [Manual]` → `[6.0] Release [Manual]`, with `[5.0] Release Checklist Validation [MANUAL]`
  depending on RC as before
- **AND** `UAT` has no template and no VCS roots

#### Scenario: Stages without RC

- **WHEN** the component gets no RC and the request lists one stage
- **THEN** Release depends on that stage, and the stage on Compile

#### Scenario: No stages

- **WHEN** `extraStages` is absent or empty
- **THEN** the chain is exactly the chain created before this change

#### Scenario: Checkout and parameters from Compile

- **WHEN** a stage has `checkout: COMPILE` and lists `BUILD_VERSION` in `parametersFromCompile`
- **THEN** it has Compile's VCS roots in the same order with the same checkout rules, and `BUILD_VERSION`
  set to `%dep.<Compile id>.BUILD_VERSION%`

#### Scenario: Invalid stages

- **WHEN** a stage name is blank or repeated, or a stage's template does not exist in TeamCity
- **THEN** the creator fails before creating any TeamCity object

### Requirement: The branch spec of the chain's VCS roots is configurable

`BuildChainConfig` SHALL have a `defaultBranchSpec`, `+:<default>` unless set, and `BuildChainRequest`
an optional `branchSpec` that overrides it. It SHALL be set on every VCS root the chain creates; each
root's `branch` SHALL stay the registry's branch.

#### Scenario: Code default

- **WHEN** neither the config nor the request sets a branch spec
- **THEN** every VCS root has `+:<default>`, as today

#### Scenario: Config default

- **WHEN** `defaultBranchSpec` is `+:refs/heads/*` and the request sets none
- **THEN** every VCS root has `+:refs/heads/*`, and its `branch` is the registry's branch
