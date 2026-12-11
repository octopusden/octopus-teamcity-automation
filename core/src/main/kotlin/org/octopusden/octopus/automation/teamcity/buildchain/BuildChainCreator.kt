package org.octopusden.octopus.automation.teamcity.buildchain

import feign.FeignException
import org.octopusden.octopus.components.registry.client.ComponentsRegistryServiceClient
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
    private val preflight = BuildChainPreflight(client, config)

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
        val compileTemplate = preflight.compileTemplateFor(component.buildSystem)
        val createRc = (component.distribution?.explicit == true && component.distribution?.external == true) || request.createRcForce
        preflight.requireExtraStagesCreatable(request, createRc)

        val project = client
            .createProject(
                TeamcityCreateProject(
                    id = request.projectId,
                    name = request.projectName ?: componentName,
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

        val chain = ChainUnderConstruction(project.id, buildWorkingDirectory, placement, attachOrder, placedRoots)
        val extraStages = request.extraStages.associateBy { it.name }
        for (stageName in request.stageLine) {
            when (stageName) {
                BuildChainRequest.COMPILE -> chain.createCompile(
                    compileTemplate,
                    request.parentProjectId,
                    component.buildParameters?.javaVersion,
                )
                // RC is skipped for a component without one; its place in the line is then just skipped
                BuildChainRequest.RC -> if (createRc) chain.createRcAndChecklist(request.createChecklist)
                BuildChainRequest.RELEASE -> chain.createRelease()
                else -> chain.createExtraStage(extraStages.getValue(stageName))
            }
        }
        val compileConfig = chain.compileConfig
        val releaseConfig = chain.releaseConfig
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
            rcBuildTypeId = chain.rcConfigId,
            checklistBuildTypeId = chain.checklistConfigId,
            releaseBuildTypeId = releaseConfig.id,
            extraStageBuildTypeIds = chain.extraStageConfigIds,
        )
    }

    /** The configurations created so far, in the order of the stage line. */
    private inner class ChainUnderConstruction(
        val projectId: String,
        val buildWorkingDirectory: String?,
        val placement: VcsRootPlacement,
        val attachOrder: List<Int>,
        val placedRoots: Map<Int, VcsRootPlacement.PlacedRoot>,
    ) {
        lateinit var compileConfig: TeamcityBuildType
        var previousConfig: TeamcityBuildType? = null
        var rcConfigId: String? = null
        var checklistConfigId: String? = null
        lateinit var releaseConfig: TeamcityBuildType
        val extraStageConfigIds = mutableListOf<String>()
        private var counter = 1
        private var preCompileCounter = 0

        /** The name of the next configuration: [0.1], [0.2], ... before Compile, [2.0], [3.0], ... after it. */
        fun nextName(title: String) =
            if (this::compileConfig.isInitialized) "[${++counter}.0] $title" else "[0.${++preCompileCounter}] $title"

        fun createCompile(
            template: String?,
            parentProjectId: String,
            javaVersion: String?,
        ) {
            // The name stays [1.0] wherever Compile sits in the line: its build type id is derived from it
            val created = createBuildConf(template, "[1.0] Compile & UT [AUTO]", projectId)
            compileConfig = created
            placement.attach(created.id, attachOrder, placedRoots)
            applyBuildWorkingDirectory(created.id, buildWorkingDirectory)
            val defaultJDKVersion = client.getParameter(ConfigurationType.PROJECT, parentProjectId, config.jdkVersionParameter)
            javaVersion?.takeIf { it != defaultJDKVersion }?.let { setBuildTypeParameter(created.id, config.jdkVersionParameter, it) }
            previousConfig?.let { addSnapshotDependency(created, it, DependencyFailureAction.CANCEL) }
            previousConfig = created
        }

        fun createRcAndChecklist(createChecklist: Boolean) {
            val rcConfig = createBuildConf(config.rcTemplate, nextName("Release Candidate [Manual]"), projectId)
            rcConfigId = rcConfig.id
            previousConfig?.let { addSnapshotDependency(rcConfig, it, DependencyFailureAction.CANCEL) }
            setBuildTypeParameter(rcConfig.id, "BUILD_VERSION", "%dep.${compileConfig.id}.BUILD_VERSION%")
            applyBuildWorkingDirectory(rcConfig.id, buildWorkingDirectory)

            if (createChecklist) {
                val checklistConfig = createBuildConf(
                    config.checklistTemplate,
                    nextName("Release Checklist Validation [MANUAL]"),
                    projectId,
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

        fun createRelease() {
            val created = createBuildConf(config.releaseTemplate, nextName("Release [Manual]"), projectId)
            releaseConfig = created
            applyBuildWorkingDirectory(created.id, buildWorkingDirectory)
            previousConfig?.let { addSnapshotDependency(created, it, DependencyFailureAction.CANCEL) }
            previousConfig = created
        }

        fun createExtraStage(stage: ExtraStage) {
            val stageConfig = createBuildConf(stage.template, nextName(stage.name), projectId)
            if (stage.checkout == StageCheckout.COMPILE) {
                placement.attach(stageConfig.id, attachOrder, placedRoots)
            }
            applyBuildWorkingDirectory(stageConfig.id, buildWorkingDirectory)
            previousConfig?.let { addSnapshotDependency(stageConfig, it, DependencyFailureAction.CANCEL) }
            stage.parametersFrom.forEach { (source, names) ->
                val sourceId = if (source == BuildChainRequest.COMPILE) compileConfig.id else checkNotNull(rcConfigId)
                names.forEach { setBuildTypeParameter(stageConfig.id, it, "%dep.$sourceId.$it%") }
            }
            previousConfig = stageConfig
            extraStageConfigIds.add(stageConfig.id)
        }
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
