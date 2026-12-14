package org.octopusden.octopus.teamcityautomationservice.service.impl

import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.COMPONENT_ID
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.CONFIGURATION
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.MINOR_VERSION
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.PARENT_PROJECT_ID
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.STATE
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.STATE_COMPLETE
import java.util.UUID

/**
 * What the project's own parameters say about the chain: who it was created for, and whether creation
 * finished. They are set on the project first, with the state incomplete, and the state is set to complete last.
 */
data class BuildChainMarker(
    val componentId: UUID,
    val minorVersion: String,
    val parentProjectId: String,
    val provisioningConfiguration: String,
    val complete: Boolean,
) {
    companion object {
        /**
         * The marker in a project's own parameters, or null when one of the four identity values is missing.
         * An unreadable componentId is the same answer as a missing one.
         */
        @Suppress("SwallowedException")
        fun of(project: TeamcityProject): BuildChainMarker? {
            return try {
                BuildChainMarker(
                    UUID.fromString(project.ownParameter(COMPONENT_ID) ?: return null),
                    project.ownParameter(MINOR_VERSION) ?: return null,
                    project.ownParameter(PARENT_PROJECT_ID) ?: return null,
                    project.ownParameter(CONFIGURATION) ?: return null,
                    project.ownParameter(STATE) == STATE_COMPLETE,
                )
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
