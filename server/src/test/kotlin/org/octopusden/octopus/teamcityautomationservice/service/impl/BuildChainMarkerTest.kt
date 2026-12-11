package org.octopusden.octopus.teamcityautomationservice.service.impl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.UUID

class BuildChainMarkerTest {
    @Test
    fun describesAnIncompleteChain() {
        assertEquals(
            "octopus-provisioning:v1 componentId=$COMPONENT_ID minorVersion=1.0 parentProjectId=Parent " +
                "provisioningConfiguration=test@1 state=incomplete",
            MARKER.toDescription(),
        )
    }

    @Test
    fun describesACompleteChain() {
        assertEquals(
            "octopus-provisioning:v1 componentId=$COMPONENT_ID minorVersion=1.0 parentProjectId=Parent " +
                "provisioningConfiguration=test@1 state=complete",
            MARKER.copy(complete = true).toDescription(),
        )
    }

    @Test
    fun parsesWhatItDescribes() {
        assertEquals(MARKER, BuildChainMarker.parse(MARKER.toDescription()))
        assertEquals(MARKER.copy(complete = true), BuildChainMarker.parse(MARKER.copy(complete = true).toDescription()))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = [
            "",
            "  ",
            "some other description",
            "octopus-provisioning:v2 componentId=$ID minorVersion=1.0 parentProjectId=P provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 minorVersion=1.0 parentProjectId=P provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 componentId=$ID parentProjectId=P provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 componentId=$ID minorVersion=1.0 provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 componentId=$ID minorVersion=1.0 parentProjectId=P state=complete",
            "octopus-provisioning:v1 componentId=$ID minorVersion=1.0 parentProjectId=P provisioningConfiguration=c",
            "octopus-provisioning:v1 componentId=$ID componentId=$ID minorVersion=1.0 parentProjectId=P " +
                "provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 componentId=not-a-uuid minorVersion=1.0 parentProjectId=P provisioningConfiguration=c state=complete",
            "octopus-provisioning:v1 componentId=$ID minorVersion=1.0 parentProjectId=P provisioningConfiguration=c state=done",
        ],
    )
    fun rejectsADescriptionThatIsNotAMarker(description: String?) {
        assertNull(BuildChainMarker.parse(description))
    }

    companion object {
        private const val ID = "0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f"
        private val COMPONENT_ID = UUID.fromString(ID)
        private val MARKER = BuildChainMarker(COMPONENT_ID, "1.0", "Parent", "test@1", complete = false)
    }
}
