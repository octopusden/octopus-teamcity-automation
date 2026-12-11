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

### Requirement: Extra stages are placed in one straight line

`BuildChainRequest` SHALL accept `extraStages` (each with a `name`, and optionally a `template`, `checkout`
and `parametersFrom`) and an optional `stageOrder` listing `COMPILE`, `RC`, `RELEASE` and every extra stage.
Each entry SHALL depend on the entry before it; without `stageOrder` the stages SHALL follow Compile in
list order. `BuildChainResult.extraStageBuildTypeIds` SHALL list their ids in line order.

#### Scenario: Stages before RC

- **WHEN** the component gets an RC and `stageOrder` is `COMPILE`, `Deploy to QA [Manual]`, `UAT`, `RC`, `RELEASE`
- **THEN** the chain is `[1.0] Compile & UT [AUTO]` → `[2.0] Deploy to QA [Manual]` → `[3.0] UAT` →
  `[4.0] Release Candidate [Manual]` → `[6.0] Release [Manual]`, with `[5.0] Release Checklist Validation [MANUAL]`
  depending on RC as before

#### Scenario: Stage before Compile

- **WHEN** `stageOrder` is `License Check`, `COMPILE`, `RC`, `RELEASE`
- **THEN** `[0.1] License Check` has no dependency, Compile depends on it and is still named
  `[1.0] Compile & UT [AUTO]`, and RC is `[2.0]`

#### Scenario: Stages between RC and Release

- **WHEN** `stageOrder` is `COMPILE`, `RC`, `Deploy to Staging [Manual]`, `RELEASE`
- **THEN** Deploy to Staging depends on RC, Release on Deploy to Staging, and Checklist on RC

#### Scenario: No RC for this component

- **WHEN** the component gets no RC and `stageOrder` is `COMPILE`, `UAT`, `RC`, `RELEASE`
- **THEN** UAT depends on Compile and Release on UAT

#### Scenario: No order given

- **WHEN** the request lists stages and no `stageOrder`
- **THEN** the stages follow Compile in list order, before RC or Release

#### Scenario: No stages

- **WHEN** `extraStages` and `stageOrder` are absent
- **THEN** the chain is exactly the chain created before this change

#### Scenario: Stages after Release are rejected

- **WHEN** a stage comes after `RELEASE`
- **THEN** the request is rejected with `400` naming the stage, until such a stage can take an artifact
  dependency on an existing Release

#### Scenario: Checkout and parameters from earlier stages

- **WHEN** a stage before Release has `checkout: COMPILE` and `parametersFrom` `{ RC: [BUILD_VERSION] }`
- **THEN** it has Compile's VCS roots in the same order with the same checkout rules, and `BUILD_VERSION`
  set to `%dep.<RC id>.BUILD_VERSION%`

#### Scenario: Empty stage

- **WHEN** a stage has no template
- **THEN** it is a build configuration with no template and, without `checkout: COMPILE`, no VCS roots

### Requirement: Extra stages are checked before anything is created

The creator SHALL fail before creating any TeamCity object when an extra stage name is blank, untrimmed,
repeated or one of `COMPILE`, `RC`, `RELEASE`; when `stageOrder` does not
list `COMPILE`, `RC` and `RELEASE` once each with `COMPILE` before `RC`, `RC` before `RELEASE` and `RELEASE` last, or does not list every extra stage exactly once and
nothing else; when a `parametersFrom` source is not earlier in the line or does not exist for this
component; when a `parametersFrom` name is not made only of letters, digits, `.`, `_` and `-`;
or when a stage's template does not exist in TeamCity.

#### Scenario: Unknown template

- **WHEN** a stage names a template TeamCity does not have
- **THEN** the creator fails naming the template, and no TeamCity object is created

#### Scenario: Parameters from a later stage

- **WHEN** a stage before RC asks for parameters from `RELEASE`
- **THEN** the creator fails naming the stage, and no TeamCity object is created

#### Scenario: Parameters from a missing RC

- **WHEN** the component gets no RC and a stage asks for parameters from `RC`
- **THEN** the creator fails naming the stage, and no TeamCity object is created

#### Scenario: Order and stages disagree

- **WHEN** `stageOrder` misses an extra stage, lists an unknown name, or puts `RELEASE` before `RC`
- **THEN** the creator fails, and no TeamCity object is created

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
