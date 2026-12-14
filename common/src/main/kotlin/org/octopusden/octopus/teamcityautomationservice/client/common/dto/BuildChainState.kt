package org.octopusden.octopus.teamcityautomationservice.client.common.dto

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue

/** Whether a chain's project exists and was finished: nothing at its fixed id, a project that was not finished, or a finished one. */
enum class BuildChainState {
    ABSENT,
    INCOMPLETE,
    COMPLETE,

    /** A value this client does not know, sent by a newer server. */
    @JsonEnumDefaultValue
    UNKNOWN,
}
