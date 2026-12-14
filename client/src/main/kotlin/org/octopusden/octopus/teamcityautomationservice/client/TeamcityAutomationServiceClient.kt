package org.octopusden.octopus.teamcityautomationservice.client

import feign.Headers
import feign.Param
import feign.RequestLine
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import java.util.UUID

interface TeamcityAutomationServiceClient {
    @RequestLine("POST /rest/api/1/build-chains")
    @Headers("Content-Type: application/json")
    fun createBuildChain(request: CreateBuildChainRequest): BuildChainDTO

    @RequestLine("GET /rest/api/1/build-chains/{componentId}/{minorVersion}?component={component}&parentProjectId={parentProjectId}")
    fun getBuildChainState(
        @Param("componentId") componentId: UUID,
        @Param("minorVersion") minorVersion: String,
        @Param("component") component: String,
        @Param("parentProjectId") parentProjectId: String? = null,
    ): BuildChainStateDTO
}
