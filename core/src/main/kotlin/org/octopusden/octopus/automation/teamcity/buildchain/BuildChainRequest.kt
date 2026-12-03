package org.octopusden.octopus.automation.teamcity.buildchain

data class BuildChainRequest(
    val parentProjectId: String,
    val componentName: String,
    val minorVersion: String,
    /** Adds the Release Checklist Validation configuration; applies only when an RC is created. */
    val createChecklist: Boolean = true,
    /** Creates the RC configuration even for a component that is not explicitly and externally distributed. */
    val createRcForce: Boolean = false,
    /** The id of the component's project; TeamCity generates one when null. */
    val projectId: String? = null,
    /** The branch spec of every VCS root; [BuildChainConfig.defaultBranchSpec] when null. */
    val branchSpec: String? = null,
    /** Created in list order after Compile, unless [stageOrder] places them elsewhere. */
    val extraStages: List<ExtraStage> = emptyList(),
    /** The whole line: [COMPILE], [RC], [RELEASE] and every extra stage name, each once, [COMPILE] first and [RC] before [RELEASE]. */
    val stageOrder: List<String>? = null,
) {
    /** The stages in the order they depend on each other. */
    val stageLine: List<String> = stageOrder ?: (listOf(COMPILE) + extraStages.map { it.name } + listOf(RC, RELEASE))

    init {
        requireTrimmed("parentProjectId", parentProjectId)
        requireTrimmed("componentName", componentName)
        requireTrimmed("minorVersion", minorVersion)
        val stageNames = extraStages.map { it.name }
        stageNames.forEach { requireTrimmed("extra stage name", it) }
        require(stageNames.distinct().size == stageNames.size) { "extra stage names are not unique" }
        require(stageNames.none { it in listOf(COMPILE, RC, RELEASE) }) { "extra stage name is $COMPILE, $RC or $RELEASE" }
        stageOrder?.let { order ->
            require(order.firstOrNull() == COMPILE) { "stageOrder does not start with $COMPILE" }
            require(order.sorted() == (stageNames + listOf(COMPILE, RC, RELEASE)).sorted()) {
                "stageOrder is not $COMPILE, $RC, $RELEASE and every extra stage once each"
            }
            require(order.indexOf(RC) < order.indexOf(RELEASE)) { "stageOrder has $RELEASE before $RC" }
        }
        extraStages.forEach { stage ->
            stage.parametersFrom.keys.forEach { source ->
                require(source in listOf(COMPILE, RC, RELEASE)) {
                    "extra stage '${stage.name}' takes parameters from $source, not $COMPILE, $RC or $RELEASE"
                }
                require(stageLine.indexOf(source) < stageLine.indexOf(stage.name)) {
                    "extra stage '${stage.name}' takes parameters from $source, which is not before it"
                }
            }
        }
    }

    // The component name becomes the TeamCity project name, so surrounding whitespace would end up in it.
    private fun requireTrimmed(
        name: String,
        value: String,
    ) {
        require(value.isNotBlank()) { "$name is blank" }
        require(value == value.trim()) { "$name has leading or trailing whitespace: '$value'" }
    }

    companion object {
        const val COMPILE = "COMPILE"
        const val RC = "RC"
        const val RELEASE = "RELEASE"
    }
}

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

/** [COMPILE] attaches Compile's VCS roots to the stage. */
enum class StageCheckout { COMPILE, NONE }
