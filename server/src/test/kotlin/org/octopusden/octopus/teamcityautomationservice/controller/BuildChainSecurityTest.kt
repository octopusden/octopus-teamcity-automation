package org.octopusden.octopus.teamcityautomationservice.controller

import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.octopusden.cloud.commons.security.client.AuthServerClient
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainState
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.config.PermissionEvaluator
import org.octopusden.octopus.teamcityautomationservice.config.WebSecurityConfig
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** The build-chain endpoints require a valid token carrying CREATE_BUILD_CHAINS, with the real security configuration. */
@WebMvcTest(BuildChainController::class)
@Import(WebSecurityConfig::class, PermissionEvaluator::class)
@ActiveProfiles("test")
class BuildChainSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    @Suppress("UnusedPrivateProperty")
    private lateinit var authServerClient: AuthServerClient

    @MockBean
    private lateinit var buildChainService: BuildChainService

    @Test
    fun createWithoutATokenIsUnauthorized() {
        create(null).andExpect {
            status { isUnauthorized() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            jsonPath("$.errorCode") { value("UNAUTHORIZED") }
            jsonPath("$.errorMessage") { value("Unauthorized") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun stateWithoutATokenIsUnauthorized() {
        state(null).andExpect {
            status { isUnauthorized() }
            jsonPath("$.errorCode") { value("UNAUTHORIZED") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun createWithAnInvalidTokenIsUnauthorized() {
        mockMvc
            .post("/rest/api/1/build-chains") {
                header("Authorization", "Bearer not-a-jwt")
                contentType = MediaType.APPLICATION_JSON
                content = BODY
            }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.errorCode") { value("UNAUTHORIZED") }
                jsonPath("$.errorMessage") { value("Unauthorized") }
            }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun createWithoutThePermissionIsForbidden() {
        create(unprivilegedJwt()).andExpect {
            status { isForbidden() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            jsonPath("$.errorCode") { value("FORBIDDEN") }
            jsonPath("$.errorMessage") { value("Forbidden") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun stateWithoutThePermissionIsForbidden() {
        state(unprivilegedJwt()).andExpect {
            status { isForbidden() }
            jsonPath("$.errorCode") { value("FORBIDDEN") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun createWithThePermissionReachesTheService() {
        whenever(buildChainService.createBuildChain(any())) doReturn BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40")

        create(provisionerJwt()).andExpect { status { isCreated() } }

        verify(buildChainService).createBuildChain(any())
    }

    @Test
    fun stateWithThePermissionReachesTheService() {
        whenever(buildChainService.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")) doReturn
            BuildChainStateDTO("C_1_0", BuildChainState.ABSENT)

        state(provisionerJwt()).andExpect { status { isOk() } }

        verify(buildChainService).getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")
    }

    private fun create(token: RequestPostProcessor?): ResultActionsDsl =
        mockMvc.post("/rest/api/1/build-chains") {
            token?.let { with(it) }
            contentType = MediaType.APPLICATION_JSON
            content = BODY
        }

    private fun state(token: RequestPostProcessor?): ResultActionsDsl =
        mockMvc.get("/rest/api/1/build-chains/$COMPONENT_ID/1.0?component=component&parentProjectId=Parent") {
            token?.let { with(it) }
        }

    companion object {
        private val COMPONENT_ID = UUID.fromString("0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f")
        private val BODY =
            """{"parentProjectId":"Parent","component":"component","minorVersion":"1.0",""" +
                """"componentId":"$COMPONENT_ID","provisioningConfiguration":"test@1"}"""
    }
}
