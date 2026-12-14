package org.octopusden.octopus.teamcityautomationservice.service

import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import java.util.UUID

interface BuildChainService {
    fun createBuildChain(request: CreateBuildChainRequest): BuildChainDTO

    fun getBuildChainState(
        componentId: UUID,
        minorVersion: String,
        component: String,
        parentProjectId: String? = null,
    ): BuildChainStateDTO
}
