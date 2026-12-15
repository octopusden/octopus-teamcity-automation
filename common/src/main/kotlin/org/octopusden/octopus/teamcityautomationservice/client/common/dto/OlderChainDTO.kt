package org.octopusden.octopus.teamcityautomationservice.client.common.dto

/** A project made before chains had fixed ids, with the same component and minor version as its own parameters. */
data class OlderChainDTO(
    val projectId: String,
    val parentProjectId: String,
)
