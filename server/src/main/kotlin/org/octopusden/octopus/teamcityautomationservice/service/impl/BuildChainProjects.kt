package org.octopusden.octopus.teamcityautomationservice.service.impl

import org.octopusden.octopus.infrastructure.teamcity.client.ConfigurationType
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityClient
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.COMPONENT_ID
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.CONFIGURATION
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.MINOR_VERSION
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.PARENT_PROJECT_ID
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.STATE
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.STATE_COMPLETE
import org.octopusden.octopus.teamcityautomationservice.service.impl.BuildChainParameters.STATE_INCOMPLETE

internal fun TeamcityProject.hasOwnParameter(
    name: String,
    value: String,
) = parameters?.properties.orEmpty().any { it.name == name && it.value == value && it.inherited != true }

internal fun TeamcityProject.findChild(name: String) = projects?.projects?.find { it.name == name }

/** The value the project itself sets for the parameter; a value inherited from an ancestor does not count. */
internal fun TeamcityProject.ownParameter(name: String) =
    parameters
        ?.properties
        .orEmpty()
        .firstOrNull { it.name == name && it.inherited != true }
        ?.value

/** Sets the five parameters on the project: the identity values and the state of [marker]. */
internal fun TeamcityClient.writeMarker(
    projectId: String,
    marker: BuildChainMarker,
) {
    setParameter(ConfigurationType.PROJECT, projectId, COMPONENT_ID, marker.componentId.toString())
    setParameter(ConfigurationType.PROJECT, projectId, MINOR_VERSION, marker.minorVersion)
    setParameter(ConfigurationType.PROJECT, projectId, PARENT_PROJECT_ID, marker.parentProjectId)
    setParameter(ConfigurationType.PROJECT, projectId, CONFIGURATION, marker.provisioningConfiguration)
    setParameter(ConfigurationType.PROJECT, projectId, STATE, if (marker.complete) STATE_COMPLETE else STATE_INCOMPLETE)
}

/** An older chain for the minor version: the project's own PROJECT_VERSION is missing, not a minor version, or this one. */
internal fun TeamcityProject.blocksMinorVersion(minorVersion: String): Boolean {
    val version = ownParameter("PROJECT_VERSION")
    return version == null || !isValidMinorVersion(version) || version == minorVersion
}
