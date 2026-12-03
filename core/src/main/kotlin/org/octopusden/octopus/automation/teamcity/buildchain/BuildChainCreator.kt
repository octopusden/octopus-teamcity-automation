package org.octopusden.octopus.automation.teamcity.buildchain

import feign.FeignException
import org.octopusden.octopus.components.registry.client.ComponentsRegistryServiceClient
import org.octopusden.octopus.components.registry.core.dto.BuildSystem
import org.octopusden.octopus.components.registry.core.dto.DetailedComponent
import org.octopusden.octopus.infrastructure.teamcity.client.ConfigurationType
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityClient
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityRole
import org.octopusden.octopus.infrastructure.teamcity.client.createSnapshotDependency
import org.octopusden.octopus.infrastructure.teamcity.client.disableBuildStep
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityBuildType
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityCreateBuildType
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityCreateProject
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityLinkBuildType
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityLinkProject
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProperties
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProperty
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcitySnapshotDependency
import org.octopusden.octopus.infrastructure.teamcity.client.getBuildSteps
import org.octopusden.octopus.infrastructure.teamcity.client.getBuildType
import org.octopusden.octopus.infrastructure.teamcity.client.getProject
import org.slf4j.LoggerFactory

/**
 * Creates a component's TeamCity build chain — Compile, optional Release Candidate and Release
 * Checklist Validation, Release — under a parent project, from the component's Components Registry
 * metadata. The caller owns both clients.
 *
 * Only Compile gets the component's VCS roots. The rest of the chain never reads a checkout: it works
 * from the build registered at Compile, and releng tags the commits registered there.
 */
class BuildChainCreator(
    private val client: TeamcityClient,
    private val componentsRegistryClient: ComponentsRegistryServiceClient,
    private val config: BuildChainConfig = BuildChainConfig(),
) {
    private val log = LoggerFactory.getLogger(BuildChainCreator::class.java)

    /**
     * [parentProject] is the parent the caller has already read, if any. [onProjectCreated] gets the
     * component's project as soon as it exists, so a caller can tell what a later failure left behind.
     *
     * @throws UnsupportedBuildSystemException the component's build system has no compile template
     * @throws UnsupportedVcsTypeException a registry VCS root is not Git
     * @throws UnsupportedVcsRootLayoutException the registry VCS roots cannot be placed
     * @throws ExtraStageTemplateNotFoundException a template of an extra stage does not exist
     * @throws ExtraStageParametersFromMissingRcException an extra stage takes parameters from an RC the component does not get
     */
    @JvmOverloads
    fun create(
        request: BuildChainRequest,
        parentProject: TeamcityProject? = null,
        onProjectCreated: (TeamcityProject) -> Unit = {},
    ): BuildChainResult {
        log.info("Create build chain")
        val parent = parentProject ?: client.getProject(request.parentProjectId)
        require(parent.id == request.parentProjectId) {
            "Parent project '${parent.id}' is not the requested '${request.parentProjectId}'"
        }
        val detailedComponent = componentsRegistryClient.getDetailedComponent(request.componentName, request.minorVersion)
        return createBuildChain(request, parent, detailedComponent, onProjectCreated)
    }

    private fun createBuildChain(
        request: BuildChainRequest,
        parentProject: TeamcityProject,
        component: DetailedComponent,
        onProjectCreated: (TeamcityProject) -> Unit,
    ): BuildChainResult {
        val componentName = request.componentName
        val placement = VcsRootPlacement(client, log, componentName)
        val registryRoots = component.vcsSettings.versionControlSystemRoots
        placement.validate(registryRoots, reservedCheckoutDirectory(request.parentProjectId))
        val compileTemplate = when (component.buildSystem) {
            BuildSystem.MAVEN -> config.mavenCompileTemplate
            BuildSystem.GRADLE -> config.gradleCompileTemplate
            BuildSystem.PROVIDED -> config.gradleCompileTemplate
            BuildSystem.IN_CONTAINER -> config.gradleCompileTemplate
            else -> throw UnsupportedBuildSystemException(component.buildSystem)
        }

        val createRc = (component.distribution?.explicit == true && component.distribution?.external == true) || request.createRcForce
        request.extraStages.firstOrNull { BuildChainRequest.RC in it.parametersFrom }?.let { stage ->
            if (!createRc) throw ExtraStageParametersFromMissingRcException(stage.name)
        }
        request.extraStages.mapNotNull { it.template }.forEach { template ->
            try {
                client.getBuildType(template)
            } catch (e: FeignException.NotFound) {
                throw ExtraStageTemplateNotFoundException(template)
            }
        }

        val project = client
            .createProject(
                TeamcityCreateProject(
                    id = request.projectId,
                    name = componentName,
                    parentProject = TeamcityLinkProject(id = parentProject.id),
                ),
            ).also(onProjectCreated)
        val buildWorkingDirectory = component.vcsSettings.buildWorkingDirectory?.takeIf { it.isNotBlank() }
        val placedRoots = placement.createAll(project.id, registryRoots, request.branchSpec ?: config.defaultBranchSpec)
        val attachOrder = placement.attachOrder(registryRoots, buildWorkingDirectory)
        log.info(
            "Attach order for '{}': {}",
            componentName,
            attachOrder.map { placedRoots.getValue(it).vcsRoot.name },
        )
        if (buildWorkingDirectory != null) {
            log.info(
                "Component '{}': BUILD_VERSION_FORMAT_FILE set to '{}/build-version-format.properties' on every " +
                    "created configuration with a 'Calculate Build Version' step; takes effect only once templates " +
                    "${config.gradleCompileTemplate}/${config.mavenCompileTemplate} read this parameter in that step",
                componentName,
                buildWorkingDirectory,
            )
        }

        var counter = 0
        val compileConfig = createBuildConf(
            compileTemplate,
            "[${++counter}.0] Compile & UT [AUTO]",
            project.id,
        )
        placement.attach(compileConfig.id, attachOrder, placedRoots)
        applyBuildWorkingDirectory(compileConfig.id, buildWorkingDirectory)
        val defaultJDKVersion = client.getParameter(ConfigurationType.PROJECT, request.parentProjectId, config.jdkVersionParameter)
        component.buildParameters?.javaVersion?.takeIf { it != defaultJDKVersion }?.let { projectJDKVersion ->
            setBuildTypeParameter(compileConfig.id, config.jdkVersionParameter, projectJDKVersion)
        }
        val extraStages = request.extraStages.associateBy { it.name }
        val extraStageConfigIds = mutableListOf<String>()
        var rcConfigId: String? = null
        var checklistConfigId: String? = null
        lateinit var releaseConfig: TeamcityBuildType
        var previousConfig = compileConfig
        for (stageName in request.stageLine.drop(1)) {
            when (stageName) {
                // RC is skipped for a component without one; its place in the line is then just skipped
                BuildChainRequest.RC -> if (createRc) {
                    val rcConfig = createBuildConf(
                        config.rcTemplate,
                        "[${++counter}.0] Release Candidate [Manual]",
                        project.id,
                    )
                    rcConfigId = rcConfig.id
                    addSnapshotDependency(rcConfig, previousConfig, DependencyFailureAction.CANCEL)
                    setBuildTypeParameter(rcConfig.id, "BUILD_VERSION", "%dep.${compileConfig.id}.BUILD_VERSION%")
                    applyBuildWorkingDirectory(rcConfig.id, buildWorkingDirectory)

                    if (request.createChecklist) {
                        val checklistConfig = createBuildConf(
                            config.checklistTemplate,
                            "[${++counter}.0] Release Checklist Validation [MANUAL]",
                            project.id,
                        )
                        checklistConfigId = checklistConfig.id
                        applyBuildWorkingDirectory(checklistConfig.id, buildWorkingDirectory)
                        addSnapshotDependency(checklistConfig, rcConfig, DependencyFailureAction.CANCEL)
                        setBuildTypeParameter(
                            checklistConfig.id,
                            "BUILD_VERSION",
                            "%dep.${compileConfig.id}.BUILD_VERSION%",
                        )
                    }
                    previousConfig = rcConfig
                }
                BuildChainRequest.RELEASE -> {
                    releaseConfig = createBuildConf(
                        config.releaseTemplate,
                        "[${++counter}.0] Release [Manual]",
                        project.id,
                    )
                    applyBuildWorkingDirectory(releaseConfig.id, buildWorkingDirectory)
                    addSnapshotDependency(releaseConfig, previousConfig, DependencyFailureAction.CANCEL)
                    previousConfig = releaseConfig
                }
                else -> {
                    val stage = extraStages.getValue(stageName)
                    val stageConfig = createBuildConf(stage.template, "[${++counter}.0] ${stage.name}", project.id)
                    if (stage.checkout == StageCheckout.COMPILE) {
                        placement.attach(stageConfig.id, attachOrder, placedRoots)
                    }
                    applyBuildWorkingDirectory(stageConfig.id, buildWorkingDirectory)
                    addSnapshotDependency(stageConfig, previousConfig, DependencyFailureAction.CANCEL)
                    stage.parametersFrom.forEach { (source, names) ->
                        val sourceId = when (source) {
                            BuildChainRequest.COMPILE -> compileConfig.id
                            BuildChainRequest.RC -> checkNotNull(rcConfigId)
                            else -> releaseConfig.id
                        }
                        names.forEach { setBuildTypeParameter(stageConfig.id, it, "%dep.$sourceId.$it%") }
                    }
                    previousConfig = stageConfig
                    extraStageConfigIds.add(stageConfig.id)
                }
            }
        }
        disableBuildStep(releaseConfig.id, "IncrementTeamCityBuildConfigurationParameter")
        setBuildTypeParameter(releaseConfig.id, "BUILD_VERSION", "%dep.${compileConfig.id}.BUILD_VERSION%")
        setBuildTypeParameter(releaseConfig.id, "BASE_CONFIGURATION_ID", compileConfig.id)
        setProjectParameter(project.id, "COMPONENT_NAME", componentName)
        setProjectParameter(project.id, "PROJECT_VERSION", request.minorVersion)
        (
            listOfNotNull(component.componentOwner) +
                (component.releaseManager?.split(",") ?: emptyList())
        ).map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .forEach { assignProjectAdminRoleToUser(project.id, it) }
        return BuildChainResult(
            projectId = project.id,
            compileBuildTypeId = compileConfig.id,
            rcBuildTypeId = rcConfigId,
            checklistBuildTypeId = checklistConfigId,
            releaseBuildTypeId = releaseConfig.id,
            extraStageBuildTypeIds = extraStageConfigIds,
        )
    }

    /** Read as `JDK_VERSION` is read today; absent on a parent project means no reserved value to collide with. */
    private fun reservedCheckoutDirectory(parentProjectId: String): String? =
        try {
            client.getParameter(ConfigurationType.PROJECT, parentProjectId, "RELEASE_NOTES_REPORT_TEMPLATE_CHECKOUT_DIR")
        } catch (e: FeignException.NotFound) {
            null
        }

    /**
     * WORK_DIR/COMPONENT_CONFIG_DIR on every created configuration when a Build Working Directory
     * is set. Also BUILD_VERSION_FORMAT_FILE, but only on a configuration that already has a
     * 'Calculate Build Version' step, which is where the compile templates are expected to read it.
     * The templates do not read it yet, so until they do the parameter is set but has no effect.
     */
    private fun applyBuildWorkingDirectory(
        buildTypeId: String,
        buildWorkingDirectory: String?,
    ) {
        buildWorkingDirectory?.let {
            val value = "%teamcity.build.checkoutDir%/$it"
            setBuildTypeParameter(buildTypeId, "WORK_DIR", value)
            setBuildTypeParameter(buildTypeId, "COMPONENT_CONFIG_DIR", value)
            val hasCalculateBuildVersionStep = client.getBuildSteps(buildTypeId).steps.any { step ->
                step.type ==
                    CALCULATE_BUILD_VERSION_STEP_TYPE
            }
            if (hasCalculateBuildVersionStep) {
                setBuildTypeParameter(buildTypeId, "BUILD_VERSION_FORMAT_FILE", "$it/build-version-format.properties")
            }
        }
    }

    private fun createBuildConf(
        templateId: String?,
        name: String,
        projectId: String,
    ) = client.createBuildType(
        TeamcityCreateBuildType(
            template = templateId?.let { TeamcityLinkBuildType(id = it) },
            name = name,
            project = TeamcityLinkProject(id = projectId),
        ),
    )

    private fun addSnapshotDependency(
        buildType: TeamcityBuildType,
        sourceBuildType: TeamcityBuildType,
        onDependencyFailure: DependencyFailureAction,
    ) {
        client.createSnapshotDependency(
            buildType.id,
            TeamcitySnapshotDependency(
                id = requireNotNull(sourceBuildType.name) { "Build type name is null for ${sourceBuildType.id}" },
                type = "snapshot_dependency",
                properties = TeamcityProperties(
                    listOf(
                        TeamcityProperty("run-build-if-dependency-failed", onDependencyFailure.value),
                        TeamcityProperty("run-build-if-dependency-failed-to-start", onDependencyFailure.value),
                        TeamcityProperty("run-build-on-the-same-agent", "false"),
                        TeamcityProperty("take-started-build-with-same-revisions", "true"),
                        TeamcityProperty("take-successful-builds-only", "true"),
                    ),
                ),
                sourceBuildType = TeamcityLinkBuildType(sourceBuildType.id),
            ),
        )
    }

    private fun setBuildTypeParameter(
        buildTypeId: String,
        name: String,
        value: String,
    ) = client.setParameter(ConfigurationType.BUILD_TYPE, buildTypeId, name, value).also {
        log.info("Set parameter $name value $value for build configuration with id $buildTypeId")
    }

    private fun setProjectParameter(
        projectId: String,
        name: String,
        value: String,
    ) = client.setParameter(ConfigurationType.PROJECT, projectId, name, value).also {
        log.info("Set parameter $name value $value for project with id $projectId")
    }

    private fun assignProjectAdminRoleToUser(
        projectId: String,
        username: String,
    ) {
        try {
            client.assignProjectRoleToUser(username, TeamcityRole.PROJECT_ADMIN, projectId)
            log.info("Assigned PROJECT_ADMIN role to user $username for project $projectId")
        } catch (e: FeignException.NotFound) {
            log.warn("Failed to assign PROJECT_ADMIN role to user '{}' for project '{}': user not found in TeamCity", username, projectId)
        }
    }

    private fun disableBuildStep(
        buildTypeId: String,
        stepNameOrType: String,
        disable: Boolean = true,
    ) {
        client
            .getBuildSteps(buildTypeId)
            .steps
            .find { step -> step.name == stepNameOrType || step.type == stepNameOrType }
            ?.let { step -> client.disableBuildStep(buildTypeId, step.id, disable) }
            ?: log.warn("Skip disable build step '{}' not found for build type {}", stepNameOrType, buildTypeId)
    }

    private companion object {
        const val CALCULATE_BUILD_VERSION_STEP_TYPE = "CalculateBuildVersion"
    }
}
