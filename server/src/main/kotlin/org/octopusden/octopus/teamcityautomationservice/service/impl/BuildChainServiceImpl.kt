package org.octopusden.octopus.teamcityautomationservice.service.impl

import feign.FeignException
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainConfig
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainCreator
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainException
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainRequest
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainResult
import org.octopusden.octopus.automation.teamcity.buildchain.ExtraStage
import org.octopusden.octopus.automation.teamcity.buildchain.StageCheckout
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityClient
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject
import org.octopusden.octopus.infrastructure.teamcity.client.dto.locator.ProjectLocator
import org.octopusden.octopus.infrastructure.teamcity.client.dto.locator.PropertyLocator
import org.octopusden.octopus.infrastructure.teamcity.client.getBuildTypes
import org.octopusden.octopus.infrastructure.teamcity.client.getProject
import org.octopusden.octopus.infrastructure.teamcity.client.setProjectDescription
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainMarkerDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainState
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.ConflictReason
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.OlderChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.AlreadyExistsException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ForbiddenException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.NotFoundException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.PartiallyCreatedException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UnsupportedComponentException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UpstreamException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ValidationException
import org.octopusden.octopus.teamcityautomationservice.config.BuildChainsProperties
import org.octopusden.octopus.teamcityautomationservice.config.ComponentsRegistryProperties
import org.octopusden.octopus.teamcityautomationservice.config.TeamcityProperties
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.UUID
import org.octopusden.octopus.components.registry.core.exceptions.NotFoundException as RegistryNotFoundException

/**
 * Creates the chain with the library's BuildChainCreator; this class only adds what a service
 * caller needs on top of it: a check that nothing exists yet, and an account of what exists after a
 * failure. The servers and the TeamCity account are the configured ones, not the caller's.
 */
@Service
class BuildChainServiceImpl(
    private val teamcityClient: TeamcityClient,
    private val buildChainCreator: BuildChainCreator,
    buildChainConfig: BuildChainConfig,
    private val buildChainsProperties: BuildChainsProperties,
    teamcityProperties: TeamcityProperties,
    componentsRegistryProperties: ComponentsRegistryProperties,
) : BuildChainService {
    private val servers = Servers(
        baseUrlOf(teamcityProperties.url, "teamcity.url"),
        baseUrlOf(componentsRegistryProperties.url, "components-registry.url"),
    )

    private val allowedTemplates = buildChainsProperties.allowedTemplates + with(buildChainConfig) {
        listOf(gradleCompileTemplate, mavenCompileTemplate, rcTemplate, checklistTemplate, releaseTemplate)
    }

    // Whatever fails after the pre-flight, the caller must learn what is left in TeamCity.
    @Suppress("TooGenericExceptionCaught")
    override fun createBuildChain(request: CreateBuildChainRequest): BuildChainDTO {
        log.info(
            "Create build chain for '{}' {} under '{}'",
            request.component,
            request.minorVersion,
            request.parentProjectId,
        )
        val buildChainRequest = request.toBuildChainRequest()
        val call = Call(
            request.component,
            request.minorVersion,
            fixedProjectId(request.componentId, request.minorVersion),
            request.parentProjectId,
            servers,
        )
        requireAllowed(request, call)

        // Before any mutation: proves the credentials and the parent, and refuses a re-run.
        val parentProject = getParentProject(request.parentProjectId, call)
        getProjectAtFixedId(call)?.let { existing ->
            throw AlreadyExistsException(
                "A chain for '${request.component}' ${request.minorVersion} already exists as '${existing.id}'",
                existing.id,
                ConflictReason.FIXED_ID_TAKEN,
            )
        }
        findOlderChains(call).firstOrNull()?.let { older ->
            throw AlreadyExistsException(
                "A chain for '${request.component}' ${request.minorVersion} already exists as '${older.id}', " +
                    "made before chains had fixed ids",
                older.id,
                ConflictReason.OLDER_CHAIN,
            )
        }
        parentProject.findChild(request.component)?.let { existing ->
            throw AlreadyExistsException(
                "Project '${request.component}' already exists under '${request.parentProjectId}' as '${existing.id}'. " +
                    "Delete it in TeamCity to create the chain again",
                existing.id,
            )
        }

        var createdProject: TeamcityProject? = null
        val result = try {
            val created = buildChainCreator.create(buildChainRequest, parentProject) {
                createdProject = it
                // Before the project gets anything else, so that a failure leaves it saying it is unfinished.
                teamcityClient.setProjectDescription(it.id, request.toMarker(complete = false).toDescription())
            }
            // Last, so that only a finished chain says it is complete.
            teamcityClient.setProjectDescription(created.projectId, request.toMarker(complete = true).toDescription())
            created
        } catch (e: BuildChainException) {
            throw UnsupportedComponentException(e.message.orEmpty(), e)
        } catch (e: RegistryNotFoundException) {
            throw NotFoundException(e.message.orEmpty(), e)
        } catch (e: Exception) {
            // Only the project this call created is reported: another request may have created one under the same name.
            throw createdProject?.let { partiallyCreated(call, it.id, e) }
                ?: createdConcurrently(call, e)
                ?: toServiceException(e, call)
        }
        log.info("Created build chain for '{}': {}", request.component, result)
        return result.toDTO()
    }

    /** Reads only: the project at the fixed id says whether the chain exists and was finished. */
    override fun getBuildChainState(
        componentId: UUID,
        minorVersion: String,
        component: String,
    ): BuildChainStateDTO {
        log.info("Read the state of the build chain for '{}' {}", component, minorVersion)
        requireValidMinorVersion(minorVersion)
        val projectId = fixedProjectId(componentId, minorVersion)
        val call = Call(component, minorVersion, projectId, null, servers)

        val project = getProjectAtFixedId(call)
            ?: return BuildChainStateDTO(
                projectId,
                BuildChainState.ABSENT,
                olderChains = findOlderChains(call).map { OlderChainDTO(it.id, it.parentProjectId.orEmpty()) },
            )
        val marker = BuildChainMarker.parse(project.description)
        return BuildChainStateDTO(
            projectId,
            if (marker?.complete == true) BuildChainState.COMPLETE else BuildChainState.INCOMPLETE,
            project.parentProjectId,
            marker?.toDTO(),
        )
    }

    // Another character could make two minor versions map to one id.
    private fun requireValidMinorVersion(minorVersion: String) {
        if (!MINOR_VERSION.matches(minorVersion)) {
            throw ValidationException("minorVersion: must contain only letters, digits and '.'")
        }
    }

    private fun CreateBuildChainRequest.toBuildChainRequest(): BuildChainRequest {
        requireValidMinorVersion(minorVersion)
        return try {
            BuildChainRequest(
                parentProjectId,
                component,
                minorVersion,
                createChecklist,
                createRcForce,
                projectId = fixedProjectId(componentId, minorVersion),
                branchSpec = branchSpec,
                extraStages = extraStages.map {
                    ExtraStage(
                        it.name,
                        it.template,
                        StageCheckout.valueOf(it.checkout.name),
                        it.parametersFrom,
                    )
                },
                stageOrder = stageOrder,
            )
        } catch (e: IllegalArgumentException) {
            throw ValidationException(e.message.orEmpty(), e)
        }
    }

    // Before CRS is read and before anything is created.
    private fun requireAllowed(
        request: CreateBuildChainRequest,
        call: Call,
    ) {
        if (!isAllowedParent(request.parentProjectId, call)) {
            throw ForbiddenException("Chains may not be created under project '${request.parentProjectId}'")
        }
        request.extraStages.mapNotNull { it.template }.firstOrNull { it !in allowedTemplates }?.let {
            throw ForbiddenException("Template '$it' may not be used by an extra stage")
        }
    }

    /** A listed project, or one below a listed project: TeamCity is asked only when the parent itself is not listed. */
    private fun isAllowedParent(
        parentProjectId: String,
        call: Call,
    ): Boolean {
        val roots = buildChainsProperties.allowedParentProjects
        if (parentProjectId in roots) {
            return true
        }
        return roots.any { root ->
            try {
                val locator = ProjectLocator(id = parentProjectId, affectedProject = ProjectLocator(id = root))
                teamcityClient.getProjectsWithLocatorAndFields(locator, "project(id)").projects.isNotEmpty()
            } catch (e: FeignException.NotFound) {
                // TeamCity answers 404 only when the root itself is missing: a misconfigured root must not hide the others.
                log.warn("Allowed parent project '{}' does not exist in TeamCity", root)
                false
            } catch (e: FeignException) {
                throw toServiceException(e, call)
            }
        }
    }

    private fun CreateBuildChainRequest.toMarker(complete: Boolean) =
        BuildChainMarker(componentId, minorVersion, parentProjectId, provisioningConfiguration, complete)

    private fun BuildChainMarker.toDTO() = BuildChainMarkerDTO(componentId, minorVersion, parentProjectId, provisioningConfiguration)

    private fun fixedProjectId(
        componentId: UUID,
        minorVersion: String,
    ) = "C_${componentId.toString().replace("-", "")}_${minorVersion.replace(".", "_")}"

    private fun getParentProject(
        parentProjectId: String,
        call: Call,
    ): TeamcityProject =
        try {
            teamcityClient.getProject(parentProjectId)
        } catch (e: FeignException.NotFound) {
            throw NotFoundException("TeamCity project '$parentProjectId' not found", e)
        } catch (e: FeignException) {
            throw toServiceException(e, call)
        }

    private fun getProjectAtFixedId(call: Call): TeamcityProject? =
        try {
            teamcityClient.getProject(call.projectId)
        } catch (e: FeignException.NotFound) {
            null
        } catch (e: FeignException) {
            throw toServiceException(e, call)
        }

    /** A project, under any parent, that has this component and minor version as its own parameters. */
    private fun findOlderChains(call: Call): List<TeamcityProject> {
        val locator = ProjectLocator(
            parameter = listOf(
                PropertyLocator(COMPONENT_NAME, call.component, PropertyLocator.MatchType.EQUALS),
                PropertyLocator(PROJECT_VERSION, call.minorVersion, PropertyLocator.MatchType.EQUALS),
            ),
        )
        val projects = try {
            teamcityClient.getProjectsWithLocatorAndFields(locator, OLDER_CHAIN_FIELDS).projects
        } catch (e: FeignException) {
            throw toServiceException(e, call)
        }
        // The locator also matches parameters inherited from an ancestor, which do not make a project a chain.
        return projects.filter {
            it.hasOwnParameter(COMPONENT_NAME, call.component) && it.hasOwnParameter(PROJECT_VERSION, call.minorVersion)
        }
    }

    private fun TeamcityProject.hasOwnParameter(
        name: String,
        value: String,
    ) = parameters?.properties.orEmpty().any { it.name == name && it.value == value && it.inherited != true }

    private fun TeamcityProject.findChild(name: String) = projects?.projects?.find { it.name == name }

    private fun partiallyCreated(
        call: Call,
        projectId: String,
        cause: Exception,
    ): PartiallyCreatedException {
        val component = call.component
        val buildTypeIds = runCatching { teamcityClient.getBuildTypes(projectId).buildTypes.map { it.id } }
            .onFailure { log.error("Cannot list the build configurations created for '{}' in {}", component, projectId, it) }
            .getOrNull()
        log.error("Build chain for '{}' failed after creating {} with {}", component, projectId, buildTypeIds, cause)
        val created = buildTypeIds?.let { "with build configurations $it" } ?: "whose build configurations could not be listed"
        return PartiallyCreatedException(
            "Creating the build chain for '$component' failed after creating project '$projectId' $created: " +
                "${toServiceException(cause, call).message}. Delete the project in TeamCity before trying again",
            projectId,
            buildTypeIds.orEmpty(),
            cause,
        )
    }

    /** A TeamCity failure before this call created anything, while another request created the same project. */
    private fun createdConcurrently(
        call: Call,
        cause: Exception,
    ): AlreadyExistsException? {
        if (cause !is FeignException || call.serverOf(cause) != TEAMCITY) {
            return null
        }
        return runCatching { getProjectAtFixedId(call) }
            .onFailure { log.error("Cannot tell whether '{}' was created by another request", call.component, it) }
            .getOrNull()
            ?.let { existing ->
                AlreadyExistsException(
                    "Project '${existing.id}' for '${call.component}' was created by another request while this one ran",
                    existing.id,
                    ConflictReason.FIXED_ID_TAKEN,
                )
            }
    }

    private fun toServiceException(
        exception: Exception,
        call: Call,
    ): Exception {
        if (exception !is FeignException) {
            return exception
        }
        val server = call.serverOf(exception)
        val status = exception.status()
        return when {
            // The account is the service's own, so the caller cannot fix a 401: it is an upstream failure.
            server == TEAMCITY && exception is FeignException.Unauthorized ->
                UpstreamException("The service's TeamCity account was rejected by TeamCity", exception)
            server == TEAMCITY && exception is FeignException.Forbidden ->
                ForbiddenException(
                    "The service's TeamCity account has no permission for this operation" +
                        call.parentProjectId?.let { " under project '$it'" }.orEmpty(),
                    exception,
                )
            else ->
                UpstreamException(if (status > 0) "$server answered HTTP $status" else "$server is not reachable", exception)
        }
    }

    private fun BuildChainResult.toDTO() =
        BuildChainDTO(
            projectId,
            compileBuildTypeId,
            rcBuildTypeId,
            checklistBuildTypeId,
            releaseBuildTypeId,
            extraStageBuildTypeIds,
        )

    /** The servers' base URLs; the more specific one wins when a URL is under both. */
    private class Servers(
        val teamcity: BaseUrl,
        val componentsRegistry: BaseUrl,
    )

    /** What one request needs to name its errors; there is no parent when the call only reads the state. */
    private class Call(
        val component: String,
        val minorVersion: String,
        val projectId: String,
        val parentProjectId: String?,
        private val servers: Servers,
    ) {
        fun serverOf(exception: FeignException): String {
            val url = exception.request()?.url() ?: return TEAMCITY
            val inRegistry = servers.componentsRegistry.contains(url)
            val inTeamcity = servers.teamcity.contains(url)
            return if (inRegistry && (!inTeamcity || servers.componentsRegistry.depth > servers.teamcity.depth)) {
                COMPONENTS_REGISTRY
            } else {
                TEAMCITY
            }
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(BuildChainServiceImpl::class.java)
        private const val TEAMCITY = "TeamCity"
        private const val COMPONENTS_REGISTRY = "Components Registry"
        private const val COMPONENT_NAME = "COMPONENT_NAME"
        private const val PROJECT_VERSION = "PROJECT_VERSION"
        private const val OLDER_CHAIN_FIELDS = "project(id,parentProjectId,parameters(property(name,value,inherited)))"
        private val MINOR_VERSION = Regex("[A-Za-z0-9.]+")

        private fun baseUrlOf(
            url: String,
            property: String,
        ) = checkNotNull(BaseUrl.parse(url)) { "$property is not a valid URL" }
    }
}
