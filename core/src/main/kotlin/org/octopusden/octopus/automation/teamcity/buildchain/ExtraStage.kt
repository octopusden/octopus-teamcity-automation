package org.octopusden.octopus.automation.teamcity.buildchain

/**
 * A build configuration in the line between Compile and the end. Without a [template] it is empty.
 * [parametersFrom] maps an earlier stage ([BuildChainRequest.COMPILE], [BuildChainRequest.RC] or
 * [BuildChainRequest.RELEASE]) to parameter names; each name is set on this stage to that stage's value.
 */
data class ExtraStage(
    val name: String,
    val template: String? = null,
    val checkout: StageCheckout = StageCheckout.NONE,
    val parametersFrom: Map<String, List<String>> = emptyMap(),
)
