package org.octopusden.octopus.teamcityautomationservice.client.common.dto

enum class TeamcityAutomationServiceErrorCode(
    val simpleMessage: String,
) {
    OTHER("Internal server error"),
    VALIDATION("Invalid request"),
    UNAUTHORIZED("Unauthorized"),
    FORBIDDEN("Forbidden"),
    NOT_FOUND("Not found"),
    ALREADY_EXISTS("Already exists"),
    UNSUPPORTED_COMPONENT("Unsupported component"),
    PARTIALLY_CREATED("Build chain partially created"),
    UPSTREAM_ERROR("Upstream request failed"),
}
