package org.octopusden.octopus.teamcityautomationservice.controller

import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.config.AnonymousSecurityConfig
import org.octopusden.octopus.teamcityautomationservice.config.PermissionEvaluator
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import java.util.UUID

/** `auth-server.disabled=true` (ft and dev): the anonymous principal gets what `ROLE_ANONYMOUS` carries, here CREATE_BUILD_CHAINS. */
@WebMvcTest(BuildChainController::class)
@Import(AnonymousSecurityConfig::class, PermissionEvaluator::class)
@ActiveProfiles("test")
@TestPropertySource(properties = ["auth-server.disabled=true", "octopus-security.roles.ROLE_ANONYMOUS[0]=CREATE_BUILD_CHAINS"])
class AnonymousBuildChainSecurityWithRoleTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var buildChainService: BuildChainService

    @Test
    fun anonymousMayCreate() {
        whenever(buildChainService.createBuildChain(any())) doReturn BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40")

        create().andExpect { status { isCreated() } }
    }

    private fun create(): ResultActionsDsl =
        mockMvc.post("/rest/api/1/build-chains") {
            contentType = MediaType.APPLICATION_JSON
            content = BODY
        }

    companion object {
        private val BODY =
            """{"parentProjectId":"Parent","component":"component","minorVersion":"1.0",""" +
                """"componentId":"${UUID.randomUUID()}","provisioningConfiguration":"test@1"}"""
    }
}
