package org.octopusden.octopus.teamcityautomationservice.client.common.dto

/**
 * A build configuration in the line between Compile and the end. Without a [template] it is empty.
 * [parametersFrom] maps an earlier stage (`COMPILE`, `RC` or `RELEASE`) to parameter names; each name is set
 * on this stage to that stage's value.
 */
data class ExtraStageDTO(
    val name: String,
    val template: String? = null,
    val checkout: StageCheckout = StageCheckout.NONE,
    val parametersFrom: Map<String, List<String>> = emptyMap(),
)

/** `COMPILE` attaches Compile's VCS roots to the stage. */
enum class StageCheckout { COMPILE, NONE }
