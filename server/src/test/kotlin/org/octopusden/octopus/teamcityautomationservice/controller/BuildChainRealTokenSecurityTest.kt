package org.octopusden.octopus.teamcityautomationservice.controller

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.octopusden.cloud.commons.security.client.AuthServerClient
import org.octopusden.cloud.commons.security.client.dto.UserInfo
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.config.PermissionEvaluator
import org.octopusden.octopus.teamcityautomationservice.config.WebSecurityConfig
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.ResourceAccessException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Date
import java.util.UUID

/**
 * Sends real signed bearer tokens through the real [WebSecurityConfig]: the JwtDecoder (signature via a local JWKS
 * server, issuer check) and the userinfo converter. Only the userinfo call itself ([AuthServerClient]) is mocked.
 */
@WebMvcTest(BuildChainController::class)
@Import(WebSecurityConfig::class, PermissionEvaluator::class)
@ActiveProfiles("test")
class BuildChainRealTokenSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var authServerClient: AuthServerClient

    @MockBean
    private lateinit var buildChainService: BuildChainService

    @Test
    fun validTokenWithThePermissionReachesTheService() {
        whenever(authServerClient.getUserInfo(any())) doReturn UserInfo(listOf("TEAMCITY_AUTOMATION_PROVISIONER"), emptyList())
        whenever(buildChainService.createBuildChain(any())) doReturn BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40")

        create(token(ISSUER)).andExpect { status { isCreated() } }

        verify(buildChainService).createBuildChain(any())
    }

    @Test
    fun validTokenWithoutThePermissionIsForbidden() {
        whenever(authServerClient.getUserInfo(any())) doReturn UserInfo(listOf("UNPRIVILEGED"), emptyList())

        create(token(ISSUER)).andExpect {
            status { isForbidden() }
            jsonPath("$.errorCode") { value("FORBIDDEN") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun tokenOfAnotherIssuerIsUnauthorized() {
        create(token("http://other-issuer.test/realms/test")).andExpect {
            status { isUnauthorized() }
            jsonPath("$.errorCode") { value("UNAUTHORIZED") }
        }

        verifyNoInteractions(authServerClient, buildChainService)
    }

    @Test
    fun userInfoRejectingTheTokenIsUnauthorized() {
        whenever(authServerClient.getUserInfo(any())) doThrow HttpClientErrorException(HttpStatus.UNAUTHORIZED)

        create(token(ISSUER)).andExpect {
            status { isUnauthorized() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            jsonPath("$.errorCode") { value("UNAUTHORIZED") }
        }

        verifyNoInteractions(buildChainService)
    }

    @Test
    fun userInfoOutageIsUnauthorized() {
        whenever(authServerClient.getUserInfo(any())) doThrow ResourceAccessException("Connection refused")

        create(token(ISSUER)).andExpect {
            status { isUnauthorized() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            jsonPath("$.errorCode") { value("UNAUTHORIZED") }
        }

        verifyNoInteractions(buildChainService)
    }

    private fun create(token: String): ResultActionsDsl =
        mockMvc.post("/rest/api/1/build-chains") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = BODY
        }

    private fun token(issuer: String): String {
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .subject("caller")
                .expirationTime(Date(System.currentTimeMillis() + 60_000))
                .build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.keyID).build(), claims)
        jwt.sign(RSASSASigner(KEY))
        return jwt.serialize()
    }

    companion object {
        private val COMPONENT_ID = UUID.fromString("0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f")
        private val BODY =
            """{"parentProjectId":"Parent","component":"component","minorVersion":"1.0",""" +
                """"componentId":"$COMPONENT_ID","provisioningConfiguration":"test@1"}"""

        private val KEY: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()

        // Serves the public key where the decoder looks for it: <auth-server.url>/realms/<realm>/protocol/openid-connect/certs.
        private val jwksServer: HttpServer =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
                createContext("/realms/test/protocol/openid-connect/certs") { exchange ->
                    val body = JWKSet(KEY.toPublicJWK()).toString().toByteArray()
                    exchange.responseHeaders.add("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    exchange.sendResponseHeaders(HttpStatus.OK.value(), body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                start()
            }
        private val AUTH_SERVER_URL = "http://localhost:${jwksServer.address.port}"
        private val ISSUER = "$AUTH_SERVER_URL/realms/test"

        @JvmStatic
        @DynamicPropertySource
        fun authServer(registry: DynamicPropertyRegistry) {
            registry.add("auth-server.url") { AUTH_SERVER_URL }
        }
    }
}
