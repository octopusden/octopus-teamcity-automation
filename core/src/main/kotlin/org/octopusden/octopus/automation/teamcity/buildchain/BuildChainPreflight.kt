package org.octopusden.octopus.automation.teamcity.buildchain

import feign.FeignException
import org.octopusden.octopus.components.registry.core.dto.BuildSystem
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityClient
import org.octopusden.octopus.infrastructure.teamcity.client.getBuildType

/** What is checked before the first thing of a build chain is created. */
internal class BuildChainPreflight(
    private val client: TeamcityClient,
    private val config: BuildChainConfig,
) {
    fun compileTemplateFor(buildSystem: BuildSystem) =
        when (buildSystem) {
            BuildSystem.MAVEN -> config.mavenCompileTemplate
            BuildSystem.GRADLE -> config.gradleCompileTemplate
            BuildSystem.PROVIDED -> config.gradleCompileTemplate
            BuildSystem.IN_CONTAINER -> config.gradleCompileTemplate
            else -> throw UnsupportedBuildSystemException(buildSystem)
        }

    /**
     * Before anything is created: an extra stage must not need an RC the component does not get, or a missing template.
     * A 404 for a template is reported as that missing template, which names what the caller must fix.
     */
    @Suppress("SwallowedException")
    fun requireExtraStagesCreatable(
        request: BuildChainRequest,
        createRc: Boolean,
    ) {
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
    }
}
