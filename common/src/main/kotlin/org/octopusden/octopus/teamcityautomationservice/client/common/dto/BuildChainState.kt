package org.octopusden.octopus.teamcityautomationservice.client.common.dto

/** Whether a chain's project exists and was finished: nothing at its fixed id, a project that was not finished, or a finished one. */
enum class BuildChainState { ABSENT, INCOMPLETE, COMPLETE }
