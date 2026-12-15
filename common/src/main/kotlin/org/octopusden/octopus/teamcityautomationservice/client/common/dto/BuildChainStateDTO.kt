package org.octopusden.octopus.teamcityautomationservice.client.common.dto

/**
 * What TeamCity holds for a chain. The parent and the marker are set when a project exists at [projectId]: the
 * parent is the project's actual one, and the marker is null when the project lacks the parameters the service sets.
 * [olderChains] is filled only when the state is [BuildChainState.ABSENT].
 */
data class BuildChainStateDTO(
    val projectId: String,
    val state: BuildChainState,
    val parentProjectId: String? = null,
    val marker: BuildChainMarkerDTO? = null,
    val olderChains: List<OlderChainDTO> = emptyList(),
)
