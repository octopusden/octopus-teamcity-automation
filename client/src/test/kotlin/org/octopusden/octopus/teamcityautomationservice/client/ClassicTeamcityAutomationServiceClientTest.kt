package org.octopusden.octopus.teamcityautomationservice.client

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainMarkerDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainState
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.ConflictReason
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.ExtraStageDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.OlderChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.StageCheckout
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.AlreadyExistsException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ForbiddenException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.NotFoundException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.PartiallyCreatedException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UnauthorizedException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UnsupportedComponentException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UpstreamException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ValidationException
import org.octopusden.octopus.teamcityautomationservice.client.impl.ClassicTeamcityAutomationServiceClient
import org.octopusden.octopus.teamcityautomationservice.client.impl.TeamcityAutomationServiceClientParametersProvider
import java.net.InetSocketAddress
import java.util.UUID

/** Runs the client against an in-process stub of the service. */
class ClassicTeamcityAutomationServiceClientTest {
    private var status = 201
    private var contentType = "application/json"
    private var responseBody = ""
    private var receivedBody = ""
    private var receivedMethod = ""
    private var receivedUri = ""
    private var receivedAuthorization = ""
    private var tokenCalls = 0
    private var requests = 0

    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/rest/api/1/build-chains") { exchange ->
            requests++
            receivedMethod = exchange.requestMethod
            receivedUri = exchange.requestURI.toString()
            receivedAuthorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            receivedBody = exchange.requestBody.bufferedReader().readText()
            val bytes = responseBody.toByteArray()
            exchange.responseHeaders.add("Content-Type", contentType)
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    private val provider =
        object : TeamcityAutomationServiceClientParametersProvider {
            override fun getApiUrl() = "http://localhost:${server.address.port}"

            override fun getConnectTimeoutInMillis() = 5_000

            override fun getReadTimeoutInMillis() = 5_000

            override fun getBearerToken() = "token-${++tokenCalls}"
        }

    private val client = ClassicTeamcityAutomationServiceClient(provider)

    private fun providerWith(
        token: String?,
        credentials: String?,
    ) = object : TeamcityAutomationServiceClientParametersProvider by provider {
        override fun getBearerToken() = token

        override fun getBasicCredentials() = credentials
    }

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun sendsRequestAndReadsCreatedChain() {
        responseBody = """{"projectId":"P_C","compileBuildTypeId":"P_C_10","rcBuildTypeId":null,""" +
            """"checklistBuildTypeId":null,"releaseBuildTypeId":"P_C_40","extraStageBuildTypeIds":["P_C_15"],"unknown":1}"""

        val chain = client.createBuildChain(
            REQUEST.copy(
                extraStages = listOf(ExtraStageDTO("UAT", checkout = StageCheckout.COMPILE)),
                stageOrder = listOf("COMPILE", "UAT", "RC", "RELEASE"),
            ),
        )

        assertEquals(BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40", listOf("P_C_15")), chain)
        assertFalse(receivedBody.contains("teamcity"))
        assertFalse(receivedBody.contains("componentsRegistryUrl"))
        assertTrue(receivedBody.contains(""""createChecklist":true"""))
        assertTrue(receivedBody.contains(""""extraStages":[{"name":"UAT","template":null,"checkout":"COMPILE","parametersFrom":{}}]"""))
        assertTrue(receivedBody.contains(""""stageOrder":["COMPILE","UAT","RC","RELEASE"]"""))
    }

    @Test
    fun sendsAFreshBearerTokenWithEveryRequest() {
        responseBody = """{"projectId":"P_C","compileBuildTypeId":"P_C_10","rcBuildTypeId":null,""" +
            """"checklistBuildTypeId":null,"releaseBuildTypeId":"P_C_40","extraStageBuildTypeIds":[]}"""

        client.createBuildChain(REQUEST)
        assertEquals("Bearer token-1", receivedAuthorization)

        status = 200
        responseBody = """{"projectId":"C_1_0","state":"ABSENT","parentProjectId":null,"marker":null,"olderChains":[]}"""
        client.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")
        assertEquals("Bearer token-2", receivedAuthorization)
        assertEquals(2, tokenCalls)
    }

    @Test
    fun sendsBasicCredentialsWhenThereIsNoToken() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"ABSENT","parentProjectId":null,"marker":null,"olderChains":[]}"""
        val basic = ClassicTeamcityAutomationServiceClient(providerWith(token = null, credentials = "user:pass"))

        basic.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")

        assertEquals("Basic dXNlcjpwYXNz", receivedAuthorization)
    }

    @Test
    fun aProviderWithoutBasicCredentialsStillSendsItsBearerToken() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"ABSENT","parentProjectId":null,"marker":null,"olderChains":[]}"""
        val legacy = LegacyJavaParametersProvider("http://localhost:${server.address.port}")

        assertNull(legacy.getBasicCredentials())
        ClassicTeamcityAutomationServiceClient(legacy).getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")

        assertEquals("Bearer legacy-token", receivedAuthorization)
    }

    @Test
    fun failsWithoutSendingARequestWhenThereIsNoTokenAndNoCredentials() {
        val none = ClassicTeamcityAutomationServiceClient(providerWith(token = null, credentials = null))

        val e = assertThrows(IllegalArgumentException::class.java) { none.createBuildChain(REQUEST) }

        assertEquals("Bearer token or basic credentials must be provided", e.message)
        assertEquals(0, requests)
    }

    @Test
    fun readsTheStateOfAChain() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"COMPLETE","parentProjectId":"Parent","marker":{"componentId":"$COMPONENT_ID",""" +
            """"minorVersion":"1.0","parentProjectId":"Parent","provisioningConfiguration":"test@1"},"olderChains":[],"unknown":1}"""

        val state = client.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")

        assertEquals(
            BuildChainStateDTO(
                "C_1_0",
                BuildChainState.COMPLETE,
                "Parent",
                BuildChainMarkerDTO(COMPONENT_ID, "1.0", "Parent", "test@1"),
            ),
            state,
        )
        assertEquals("GET", receivedMethod)
        assertEquals("/rest/api/1/build-chains/$COMPONENT_ID/1.0?component=component&parentProjectId=Parent", receivedUri)
    }

    @Test
    fun readsAnUnknownStateAsUnknown() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"SOMETHING_NEW","parentProjectId":"Parent","marker":null,"olderChains":[]}"""

        val state = client.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")

        assertEquals(BuildChainStateDTO("C_1_0", BuildChainState.UNKNOWN, "Parent"), state)
    }

    @Test
    fun readsAnUnknownStateAsUnknownWithTheCallersOwnMapper() {
        val own = ClassicTeamcityAutomationServiceClient(provider, jacksonObjectMapper())
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"SOMETHING_NEW","parentProjectId":"Parent","marker":null,"olderChains":[]}"""

        val state = own.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")

        assertEquals(BuildChainState.UNKNOWN, state.state)
    }

    @Test
    fun doesNotChangeTheCallersMapper() {
        val mapper = jacksonObjectMapper()

        ClassicTeamcityAutomationServiceClient(provider, mapper)

        assertFalse(mapper.isEnabled(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE))
    }

    @Test
    fun readsTheOlderChainsOfAnAbsentChain() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"ABSENT","parentProjectId":null,"marker":null,""" +
            """"olderChains":[{"projectId":"Old_1","parentProjectId":"Old_Parent"}]}"""

        val state = client.getBuildChainState(COMPONENT_ID, "1.0", "my component", "Parent")

        assertEquals(
            BuildChainStateDTO("C_1_0", BuildChainState.ABSENT, olderChains = listOf(OlderChainDTO("Old_1", "Old_Parent"))),
            state,
        )
        assertEquals("/rest/api/1/build-chains/$COMPONENT_ID/1.0?component=my+component&parentProjectId=Parent", receivedUri)
    }

    @Test
    fun sendsTheParentProjectIdOfTheStateRead() {
        status = 200
        responseBody = """{"projectId":"C_1_0","state":"ABSENT","parentProjectId":null,"marker":null,"olderChains":[]}"""

        client.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent_1")

        assertEquals("/rest/api/1/build-chains/$COMPONENT_ID/1.0?component=component&parentProjectId=Parent_1", receivedUri)
    }

    @Test
    fun rethrowsTheServiceExceptionOfTheStateRead() {
        status = 400
        responseBody = """{"errorCode":"VALIDATION","errorMessage":"message"}"""

        val e = assertThrows(ValidationException::class.java) { client.getBuildChainState(COMPONENT_ID, "1_0", "component", "Parent") }

        assertEquals("message", e.message)
    }

    @ParameterizedTest
    @MethodSource("errors")
    fun rethrowsTheServiceException(
        httpStatus: Int,
        errorCode: String,
        expected: Class<out Exception>,
    ) {
        status = httpStatus
        responseBody = """{"errorCode":"$errorCode","errorMessage":"message"}"""

        val e = assertThrows(expected) { client.createBuildChain(REQUEST) }

        assertEquals("message", e.message)
    }

    @Test
    fun carriesExistingProjectOf409() {
        status = 409
        responseBody = """{"errorCode":"ALREADY_EXISTS","errorMessage":"exists","projectId":"P_C","reason":"OLDER_CHAIN"}"""

        val e = assertThrows(AlreadyExistsException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals("P_C", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
    }

    @Test
    fun readsAnUnknownConflictReasonAsUnknown() {
        status = 409
        responseBody = """{"errorCode":"ALREADY_EXISTS","errorMessage":"exists","projectId":"P_C","reason":"SOMETHING_NEW"}"""

        val e = assertThrows(AlreadyExistsException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals("P_C", e.projectId)
        assertEquals(ConflictReason.UNKNOWN, e.reason)
    }

    @Test
    fun carriesCreatedObjectsOfPartialFailure() {
        status = 502
        responseBody = """{"errorCode":"PARTIALLY_CREATED","errorMessage":"partial","projectId":"P_C","buildTypeIds":["P_C_10"]}"""

        val e = assertThrows(PartiallyCreatedException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals("P_C", e.projectId)
        assertEquals(listOf("P_C_10"), e.buildTypeIds)
    }

    @Test
    fun fallsBackToFeignForNonJsonError() {
        status = 503
        contentType = "text/plain"
        responseBody = "unavailable"

        val e = assertThrows(feign.FeignException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals(503, e.status())
    }

    @Test
    fun fallsBackToFeignForEmptyJsonError() {
        status = 502
        responseBody = ""

        val e = assertThrows(feign.FeignException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals(502, e.status())
    }

    @Test
    fun keepsTheBodyOfAJsonErrorThatIsNotAnErrorResponse() {
        status = 404
        responseBody = """{"timestamp":"now","status":404,"error":"Not Found"}"""

        val e = assertThrows(feign.FeignException::class.java) { client.createBuildChain(REQUEST) }

        assertEquals(404, e.status())
        assertEquals(responseBody, e.contentUTF8())
    }

    companion object {
        private val COMPONENT_ID = UUID.fromString("0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f")
        private val REQUEST = CreateBuildChainRequest("Parent", "component", "1.0", COMPONENT_ID, "test@1")

        @JvmStatic
        fun errors(): List<Arguments> =
            listOf(
                Arguments.of(400, "VALIDATION", ValidationException::class.java),
                Arguments.of(401, "UNAUTHORIZED", UnauthorizedException::class.java),
                Arguments.of(403, "FORBIDDEN", ForbiddenException::class.java),
                Arguments.of(404, "NOT_FOUND", NotFoundException::class.java),
                Arguments.of(422, "UNSUPPORTED_COMPONENT", UnsupportedComponentException::class.java),
                Arguments.of(502, "UPSTREAM_ERROR", UpstreamException::class.java),
                Arguments.of(500, "OTHER", IllegalStateException::class.java),
            )
    }
}
