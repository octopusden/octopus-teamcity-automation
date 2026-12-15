package org.octopusden.octopus.teamcityautomationservice.client.common.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import java.util.UUID

/**
 * The inputs of the CLI's `create-build-chain` command, and the identity of the chain: the component
 * and the minor version fix the project id. The servers and the account come from the service's configuration.
 */
data class CreateBuildChainRequest(
    @field:NotBlank
    val parentProjectId: String,
    @field:NotBlank
    val component: String,
    @field:NotBlank
    val minorVersion: String,
    val componentId: UUID,
    /** An opaque string such as `solution@3`: stored on the project and returned, never interpreted. */
    @field:NotBlank
    @field:Pattern(regexp = "\\S+", message = "must not contain whitespace")
    val provisioningConfiguration: String,
    /** Adds the Release Checklist Validation configuration; applies only when an RC is created. */
    val createChecklist: Boolean = true,
    /** Creates the RC configuration even for a component that is not explicitly and externally distributed. */
    val createRcForce: Boolean = false,
    /** The branch spec of every VCS root; the service's default when null. */
    val branchSpec: String? = null,
    /** Build configurations created between Compile and the end, in list order unless [stageOrder] places them. */
    val extraStages: List<ExtraStageDTO> = emptyList(),
    /** The whole line: `COMPILE`, `RC`, `RELEASE` and every extra stage name, each once, `RELEASE` last; the default line when null. */
    val stageOrder: List<String>? = null,
)
