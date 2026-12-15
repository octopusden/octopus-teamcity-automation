package org.octopusden.octopus.teamcityautomationservice.service.impl

import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainRequest
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainResult
import org.octopusden.octopus.automation.teamcity.buildchain.ExtraStage
import org.octopusden.octopus.automation.teamcity.buildchain.StageCheckout
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainMarkerDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ValidationException
import java.util.UUID

private val MINOR_VERSION = Regex("[A-Za-z0-9.]+")

private const val LOCATOR_STRUCTURE = ",():"

private val PROJECT_ID = Regex("[A-Za-z0-9_]+")

internal fun isValidMinorVersion(minorVersion: String) = MINOR_VERSION.matches(minorVersion)

// Another character could make two minor versions map to one id.
internal fun requireValidMinorVersion(minorVersion: String) {
    if (!isValidMinorVersion(minorVersion)) {
        throw ValidationException("minorVersion: must contain only letters, digits and '.'")
    }
}

// These characters are locator structure and TeamCity's locator expander leaves them alone, so they would break the locator.
// The message does not echo the value: it is caller input.
internal fun requireLocatorSafe(
    name: String,
    value: String,
) {
    if (value.any { it in LOCATOR_STRUCTURE }) {
        throw ValidationException("$name: must not contain ',', '(', ')' or ':'")
    }
}

// What a TeamCity project id may contain.
internal fun requireValidProjectId(
    name: String,
    projectId: String,
) {
    if (!PROJECT_ID.matches(projectId)) {
        throw ValidationException("$name: must contain only letters, digits and '_'")
    }
}

internal fun fixedProjectId(
    componentId: UUID,
    minorVersion: String,
) = "C_${componentId.toString().replace("-", "")}_${minorVersion.replace(".", "_")}"

// TeamCity requires unique names among sibling projects, so each minor version line gets its own name.
internal fun projectName(
    component: String,
    minorVersion: String,
) = "$component $minorVersion"

internal fun CreateBuildChainRequest.toBuildChainRequest(): BuildChainRequest {
    requireValidMinorVersion(minorVersion)
    requireLocatorSafe("component", component)
    requireValidProjectId("parentProjectId", parentProjectId)
    return try {
        BuildChainRequest(
            parentProjectId,
            component,
            minorVersion,
            createChecklist,
            createRcForce,
            projectId = fixedProjectId(componentId, minorVersion),
            projectName = projectName(component, minorVersion),
            branchSpec = branchSpec,
            extraStages = extraStages.map {
                ExtraStage(
                    it.name,
                    it.template,
                    StageCheckout.valueOf(it.checkout.name),
                    it.parametersFrom,
                )
            },
            stageOrder = stageOrder,
        )
    } catch (e: IllegalArgumentException) {
        throw ValidationException(e.message.orEmpty(), e)
    }
}

internal fun CreateBuildChainRequest.toMarker(complete: Boolean) =
    BuildChainMarker(componentId, minorVersion, parentProjectId, provisioningConfiguration, complete)

internal fun BuildChainMarker.toDTO() = BuildChainMarkerDTO(componentId, minorVersion, parentProjectId, provisioningConfiguration)

internal fun BuildChainResult.toDTO() =
    BuildChainDTO(
        projectId,
        compileBuildTypeId,
        rcBuildTypeId,
        checklistBuildTypeId,
        releaseBuildTypeId,
        extraStageBuildTypeIds,
    )
