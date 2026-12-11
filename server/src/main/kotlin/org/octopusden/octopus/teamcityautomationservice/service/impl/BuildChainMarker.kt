package org.octopusden.octopus.teamcityautomationservice.service.impl

import java.util.UUID

/**
 * What the project description says about the chain: who it was created for, and whether creation
 * finished. The description is written on the project first and rewritten as complete last.
 */
data class BuildChainMarker(
    val componentId: UUID,
    val minorVersion: String,
    val parentProjectId: String,
    val provisioningConfiguration: String,
    val complete: Boolean,
) {
    fun toDescription() =
        "$PREFIX componentId=$componentId minorVersion=$minorVersion parentProjectId=$parentProjectId " +
            "provisioningConfiguration=$provisioningConfiguration state=${if (complete) COMPLETE else INCOMPLETE}"

    companion object {
        private const val PREFIX = "octopus-provisioning:v1"
        private const val COMPLETE = "complete"
        private const val INCOMPLETE = "incomplete"

        /**
         * The marker in a description, or null when it is not one this service wrote.
         * An unreadable componentId is the same answer as a missing one.
         */
        @Suppress("SwallowedException")
        fun parse(description: String?): BuildChainMarker? {
            val parts = description?.trim()?.split(" ")
            if (parts == null || parts.first() != PREFIX) {
                return null
            }
            val values = parts.drop(1).map { it.substringBefore("=") to it.substringAfter("=", "") }
            if (values.map { it.first }.toSet().size != values.size) {
                return null
            }
            val byKey = values.toMap()
            return try {
                BuildChainMarker(
                    UUID.fromString(byKey["componentId"] ?: return null),
                    byKey["minorVersion"] ?: return null,
                    byKey["parentProjectId"] ?: return null,
                    byKey["provisioningConfiguration"] ?: return null,
                    when (byKey["state"]) {
                        COMPLETE -> true
                        INCOMPLETE -> false
                        else -> return null
                    },
                )
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
