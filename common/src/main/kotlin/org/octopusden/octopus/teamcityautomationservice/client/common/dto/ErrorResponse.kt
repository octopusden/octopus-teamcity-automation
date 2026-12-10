package org.octopusden.octopus.teamcityautomationservice.client.common.dto

/**
 * [projectId] names the existing project for [TeamcityAutomationServiceErrorCode.ALREADY_EXISTS], and the
 * created one for [TeamcityAutomationServiceErrorCode.PARTIALLY_CREATED] together with [buildTypeIds].
 */
data class ErrorResponse(
    val errorCode: TeamcityAutomationServiceErrorCode,
    val errorMessage: String,
    val projectId: String? = null,
    val buildTypeIds: List<String>? = null,
    val reason: ConflictReason? = null,
)

/** Why a chain is not created: [FIXED_ID_TAKEN] is a project at the chain's fixed id, [OLDER_CHAIN] one made before ids were fixed. */
enum class ConflictReason { FIXED_ID_TAKEN, OLDER_CHAIN }
