package org.octopusden.octopus.teamcityautomationservice.client.common.dto

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue

/** Why a chain is not created: [FIXED_ID_TAKEN] is a project at the chain's fixed id, [OLDER_CHAIN] one made before ids were fixed. */
enum class ConflictReason {
    FIXED_ID_TAKEN,
    OLDER_CHAIN,

    /** A value this client does not know, sent by a newer server. */
    @JsonEnumDefaultValue
    UNKNOWN,
}
