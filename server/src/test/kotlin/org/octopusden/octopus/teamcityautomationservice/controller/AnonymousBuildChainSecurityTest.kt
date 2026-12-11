package org.octopusden.octopus.teamcityautomationservice.controller

import org.junit.jupiter.api.Test
import org.mockito.kotlin.verifyNoInteractions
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

/** `auth-server.disabled=true` (ft and dev): the anonymous principal gets what `ROLE_ANONYMOUS` carries. */
@WebMvcTest(BuildChainController::class)
@Import(AnonymousSecurityConfig::class, PermissionEvaluator::class)
@ActiveProfiles("test")
@TestPropertySource(properties = ["auth-server.disabled=true"])
class AnonymousBuildChainSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var buildChainService: BuildChainService

    @Test
    fun anonymousIsForbiddenWithoutTheRoleMapping() {
        create().andExpect {
            status { isForbidden() }
            jsonPath("$.errorCode") { value("FORBIDDEN") }
        }

        verifyNoInteractions(buildChainService)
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
