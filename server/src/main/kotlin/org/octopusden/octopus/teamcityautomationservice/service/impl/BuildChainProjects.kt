package org.octopusden.octopus.teamcityautomationservice.service.impl

import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject

internal fun TeamcityProject.hasOwnParameter(
    name: String,
    value: String,
) = parameters?.properties.orEmpty().any { it.name == name && it.value == value && it.inherited != true }

internal fun TeamcityProject.findChild(name: String) = projects?.projects?.find { it.name == name }
