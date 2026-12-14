package org.octopusden.octopus.teamcityautomationservice.controller

import jakarta.validation.Valid
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@PreAuthorize("@permissionEvaluator.hasPermission('CREATE_BUILD_CHAINS')")
@RestController
@RequestMapping("rest/api/1/build-chains")
class BuildChainController(
    private val buildChainService: BuildChainService,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun createBuildChain(
        @Valid @RequestBody request: CreateBuildChainRequest,
    ): BuildChainDTO = buildChainService.createBuildChain(request)

    @GetMapping("{componentId}/{minorVersion}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBuildChainState(
        @PathVariable componentId: UUID,
        @PathVariable minorVersion: String,
        @RequestParam component: String,
        @RequestParam(required = false) parentProjectId: String?,
    ): BuildChainStateDTO = buildChainService.getBuildChainState(componentId, minorVersion, component, parentProjectId)
}
