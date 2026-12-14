package org.octopusden.octopus.teamcityautomationservice.client.common.dto

import java.util.UUID

/** What the project's own parameters say the chain was created for; whether it finished is the state of [BuildChainStateDTO]. */
data class BuildChainMarkerDTO(
    val componentId: UUID,
    val minorVersion: String,
    val parentProjectId: String,
    val provisioningConfiguration: String,
)
