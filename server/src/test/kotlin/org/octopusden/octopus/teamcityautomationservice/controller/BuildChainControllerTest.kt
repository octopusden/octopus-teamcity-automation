package org.octopusden.octopus.teamcityautomationservice.controller

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.octopusden.cloud.commons.security.client.AuthServerClient
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainMarkerDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainState
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.BuildChainStateDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.ConflictReason
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.CreateBuildChainRequest
import org.octopusden.octopus.teamcityautomationservice.client.common.dto.OlderChainDTO
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.AlreadyExistsException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ForbiddenException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.NotFoundException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.PartiallyCreatedException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UnsupportedComponentException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UpstreamException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ValidationException
import org.octopusden.octopus.teamcityautomationservice.config.PermissionEvaluator
import org.octopusden.octopus.teamcityautomationservice.config.WebSecurityConfig
import org.octopusden.octopus.teamcityautomationservice.service.BuildChainService
import org.slf4j.LoggerFactory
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
import java.util.UUID

@WebMvcTest(BuildChainController::class)
@Import(WebSecurityConfig::class, PermissionEvaluator::class)
@ActiveProfiles("test")
class BuildChainControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    @Suppress("UnusedPrivateProperty")
    private lateinit var authServerClient: AuthServerClient

    @MockBean
    private lateinit var buildChainService: BuildChainService

    @Test
    fun createsChainAndAnswers201() {
        whenever(buildChainService.createBuildChain(any())) doReturn
            BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40")

        post(VALID_BODY).andExpect {
            status { isCreated() }
            jsonPath("$.projectId") { value("P_C") }
            jsonPath("$.compileBuildTypeId") { value("P_C_10") }
            jsonPath("$.rcBuildTypeId") { doesNotExist() }
            jsonPath("$.releaseBuildTypeId") { value("P_C_40") }
        }
        verify(buildChainService).createBuildChain(
            CreateBuildChainRequest("Parent", "component", "1.0", COMPONENT_ID, "test@1"),
        )
    }

    @ParameterizedTest
    @MethodSource("removedFieldBodies")
    fun rejectsTheRemovedFieldsWithoutEchoingTheirValues(
        field: String,
        body: String,
        message: String,
    ) {
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(ExceptionInfoHandler::class.java) as Logger
        logger.addAppender(appender)

        try {
            post(body).andExpect {
                status { isBadRequest() }
                jsonPath("$.errorCode") { value("VALIDATION") }
                jsonPath("$.errorMessage") { value(containsString(message)) }
                content { string(not(containsString(PASSWORD))) }
                content { string(not(containsString("registry:4567"))) }
                content { string(not(containsString("teamcity:8111"))) }
            }
        } finally {
            logger.detachAppender(appender)
        }

        verifyNoInteractions(buildChainService)
        val warnings = appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
        assertTrue(warnings.any { it.contains("'$field'") }, warnings.toString())
        warnings.forEach { warning ->
            assertFalse(warning.contains(PASSWORD))
            assertFalse(warning.contains("registry:4567"))
            assertFalse(warning.contains("teamcity:8111"))
        }
    }

    @Test
    fun otherUnknownFieldsStillPass() {
        whenever(buildChainService.createBuildChain(any())) doReturn
            BuildChainDTO("P_C", "P_C_10", null, null, "P_C_40")

        post(VALID_BODY.replace("\"minorVersion\"", "\"other\": 1, \"minorVersion\"")).andExpect { status { isCreated() } }
    }

    @Test
    fun rejectsBlankFieldsWithoutEchoingValues() {
        post(
            VALID_BODY
                .replace(
                    "\"component\": \"component\"",
                    "\"component\": \" \"",
                ).replace("\"minorVersion\": \"1.0\"", "\"minorVersion\": \"\""),
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value(containsString("component: must not be blank")) }
            jsonPath("$.errorMessage") { value(containsString("minorVersion: must not be blank")) }
        }
        verify(buildChainService, never()).createBuildChain(any())
    }

    @Test
    fun rejectsMissingFieldNamingOnlyTheField() {
        post(VALID_BODY.replace(",\n  \"minorVersion\": \"1.0\"", "")).andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value("minorVersion: missing or of the wrong type") }
        }
    }

    @ParameterizedTest
    @MethodSource("invalidIdentityBodies")
    fun rejectsInvalidIdentityNamingOnlyTheField(
        body: String,
        message: String,
        value: String,
    ) {
        post(body).andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value(containsString(message)) }
            content { string(not(containsString(value))) }
        }
        verify(buildChainService, never()).createBuildChain(any())
    }

    @Test
    fun rejectsMalformedBody() {
        post("{").andExpect {
            status { isBadRequest() }
            jsonPath("$.errorMessage") { value("Malformed request body") }
        }
    }

    @ParameterizedTest
    @MethodSource("serviceExceptions")
    fun mapsServiceExceptionToStatus(
        exception: Exception,
        status: Int,
        errorCode: String,
    ) {
        whenever(buildChainService.createBuildChain(any())) doThrow exception

        post(VALID_BODY).andExpect {
            status { isEqualTo(status) }
            jsonPath("$.errorCode") { value(errorCode) }
            content { string(not(containsString(PASSWORD))) }
        }
    }

    @Test
    fun namesExistingProjectIn409() {
        whenever(buildChainService.createBuildChain(any())) doThrow AlreadyExistsException("exists", "P_C", ConflictReason.FIXED_ID_TAKEN)

        post(VALID_BODY).andExpect {
            status { isConflict() }
            jsonPath("$.projectId") { value("P_C") }
            jsonPath("$.reason") { value("FIXED_ID_TAKEN") }
        }
    }

    @Test
    fun namesCreatedObjectsOnPartialFailure() {
        whenever(buildChainService.createBuildChain(any())) doThrow
            PartiallyCreatedException("partial", "P_C", listOf("P_C_10"))

        post(VALID_BODY).andExpect {
            status { isBadGateway() }
            jsonPath("$.errorCode") { value("PARTIALLY_CREATED") }
            jsonPath("$.projectId") { value("P_C") }
            jsonPath("$.buildTypeIds[0]") { value("P_C_10") }
        }
    }

    @Test
    fun hidesMessageOfUnexpectedException() {
        whenever(buildChainService.createBuildChain(any())) doThrow IllegalStateException("password=$PASSWORD")

        post(VALID_BODY).andExpect {
            status { isInternalServerError() }
            jsonPath("$.errorCode") { value("OTHER") }
            jsonPath("$.errorMessage") { value("Internal server error") }
        }
    }

    @Test
    fun keepsStatusOfWrongMethod() {
        mockMvc.get("/rest/api/1/build-chains") { with(provisionerJwt()) }.andExpect {
            status { isMethodNotAllowed() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value("Method Not Allowed") }
        }
    }

    @Test
    fun keepsStatusOfWrongMediaType() {
        mockMvc
            .post("/rest/api/1/build-chains") {
                with(provisionerJwt())
                contentType = MediaType.TEXT_PLAIN
                content = VALID_BODY
            }.andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.errorCode") { value("VALIDATION") }
                content { string(not(containsString(PASSWORD))) }
            }
        verify(buildChainService, never()).createBuildChain(any())
    }

    @Test
    fun keepsStatusOfUnknownPath() {
        mockMvc.get("/rest/api/1/unknown") { with(provisionerJwt()) }.andExpect {
            status { isNotFound() }
            jsonPath("$.errorCode") { value("NOT_FOUND") }
        }
    }

    @Test
    fun answersTheStateOfAChain() {
        whenever(buildChainService.getBuildChainState(COMPONENT_ID, "1.0", "component")) doReturn
            BuildChainStateDTO(
                "C_1_0",
                BuildChainState.COMPLETE,
                "Parent",
                BuildChainMarkerDTO(COMPONENT_ID, "1.0", "Parent", "test@1"),
            )

        getState(COMPONENT_ID.toString(), "1.0", "component").andExpect {
            status { isOk() }
            jsonPath("$.projectId") { value("C_1_0") }
            jsonPath("$.state") { value("COMPLETE") }
            jsonPath("$.parentProjectId") { value("Parent") }
            jsonPath("$.marker.componentId") { value(COMPONENT_ID.toString()) }
            jsonPath("$.marker.minorVersion") { value("1.0") }
            jsonPath("$.marker.parentProjectId") { value("Parent") }
            jsonPath("$.marker.provisioningConfiguration") { value("test@1") }
            jsonPath("$.olderChains") { isEmpty() }
        }
    }

    @Test
    fun answersTheOlderChainsOfAnAbsentChain() {
        whenever(buildChainService.getBuildChainState(COMPONENT_ID, "1.0", "component")) doReturn
            BuildChainStateDTO("C_1_0", BuildChainState.ABSENT, olderChains = listOf(OlderChainDTO("Old_1", "Old_Parent")))

        getState(COMPONENT_ID.toString(), "1.0", "component").andExpect {
            status { isOk() }
            jsonPath("$.state") { value("ABSENT") }
            jsonPath("$.olderChains[0].projectId") { value("Old_1") }
            jsonPath("$.olderChains[0].parentProjectId") { value("Old_Parent") }
        }
    }

    @Test
    fun passesTheOptionalParentProjectIdOfTheStateRead() {
        whenever(buildChainService.getBuildChainState(COMPONENT_ID, "1.0", "component", "Parent")) doReturn
            BuildChainStateDTO("C_1_0", BuildChainState.ABSENT, olderChains = listOf(OlderChainDTO("Old_1", "Parent")))

        getState(COMPONENT_ID.toString(), "1.0", "component&parentProjectId=Parent").andExpect {
            status { isOk() }
            jsonPath("$.olderChains[0].projectId") { value("Old_1") }
        }
    }

    @Test
    fun rejectsStateReadWithoutComponent() {
        mockMvc.get("/rest/api/1/build-chains/$COMPONENT_ID/1.0") { with(provisionerJwt()) }.andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
        }
        verifyNoInteractions(buildChainService)
    }

    @Test
    fun rejectsStateReadOfMalformedComponentIdWithoutEchoingIt() {
        getState("not-a-uuid-secret", "1.0", "component").andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value("componentId: of the wrong type") }
            content { string(not(containsString("not-a-uuid-secret"))) }
        }
        verifyNoInteractions(buildChainService)
    }

    @Test
    fun rejectsStateReadOfBadMinorVersion() {
        whenever(buildChainService.getBuildChainState(any(), any(), any(), anyOrNull())) doThrow
            ValidationException("minorVersion: must contain only letters, digits and '.'")

        getState(COMPONENT_ID.toString(), "1_0", "component").andExpect {
            status { isBadRequest() }
            jsonPath("$.errorCode") { value("VALIDATION") }
            jsonPath("$.errorMessage") { value(containsString("minorVersion")) }
        }
    }

    private fun getState(
        componentId: String,
        minorVersion: String,
        component: String,
    ): ResultActionsDsl = mockMvc.get("/rest/api/1/build-chains/$componentId/$minorVersion?component=$component") { with(provisionerJwt()) }

    private fun post(body: String): ResultActionsDsl =
        mockMvc.post("/rest/api/1/build-chains") {
            with(provisionerJwt())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    companion object {
        // Generated per run: no credential, not even a dummy one, is written in the sources.
        private val PASSWORD = UUID.randomUUID().toString()
        private val COMPONENT_ID = UUID.fromString("0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f")
        private val VALID_BODY =
            """
            {
              "parentProjectId": "Parent",
              "component": "component",
              "componentId": "$COMPONENT_ID",
              "provisioningConfiguration": "test@1",
              "minorVersion": "1.0"
            }
            """.trimIndent()
        private const val TEAMCITY_MESSAGE =
            "teamcity: no longer accepted; the service uses its own configured TeamCity server and account"
        private const val REGISTRY_MESSAGE =
            "componentsRegistryUrl: no longer accepted; the service uses its own configured Components Registry"

        private fun withField(entry: String) = VALID_BODY.replace("{", "{ $entry,")

        @JvmStatic
        fun removedFieldBodies(): List<Arguments> =
            listOf(
                Arguments.of(
                    "teamcity",
                    withField("\"teamcity\": { \"url\": \"http://teamcity:8111\", \"user\": \"user\", \"password\": \"$PASSWORD\" }"),
                    TEAMCITY_MESSAGE,
                ),
                Arguments.of("teamcity", withField("\"teamcity\": null"), TEAMCITY_MESSAGE),
                Arguments.of("teamcity", withField("\"teamcity\": {}"), TEAMCITY_MESSAGE),
                Arguments.of(
                    "componentsRegistryUrl",
                    withField("\"componentsRegistryUrl\": \"http://registry:4567\""),
                    REGISTRY_MESSAGE,
                ),
                Arguments.of("componentsRegistryUrl", withField("\"componentsRegistryUrl\": null"), REGISTRY_MESSAGE),
            )

        @JvmStatic
        fun invalidIdentityBodies(): List<Arguments> {
            val componentId = "\"componentId\": \"$COMPONENT_ID\""
            val configuration = "\"provisioningConfiguration\": \"test@1\""
            return listOf(
                Arguments.of(VALID_BODY.replace("$componentId,", ""), "componentId: missing or of the wrong type", "$COMPONENT_ID"),
                Arguments.of(
                    VALID_BODY.replace(componentId, "\"componentId\": \"not-a-uuid-secret\""),
                    "componentId: missing or of the wrong type",
                    "not-a-uuid-secret",
                ),
                Arguments.of(
                    VALID_BODY.replace(configuration, "\"provisioningConfiguration\": \" \""),
                    "provisioningConfiguration: must not be blank",
                    "\" \"",
                ),
                Arguments.of(
                    VALID_BODY.replace(configuration, "\"provisioningConfiguration\": \"has space@1\""),
                    "provisioningConfiguration: must not contain whitespace",
                    "has space",
                ),
            )
        }

        @JvmStatic
        fun serviceExceptions(): List<Arguments> =
            listOf(
                Arguments.of(ValidationException("invalid"), 400, "VALIDATION"),
                Arguments.of(ForbiddenException("denied"), 403, "FORBIDDEN"),
                Arguments.of(NotFoundException("missing"), 404, "NOT_FOUND"),
                Arguments.of(AlreadyExistsException("exists", "P_C"), 409, "ALREADY_EXISTS"),
                Arguments.of(UnsupportedComponentException("unsupported"), 422, "UNSUPPORTED_COMPONENT"),
                Arguments.of(PartiallyCreatedException("partial", "P_C", emptyList()), 502, "PARTIALLY_CREATED"),
                Arguments.of(UpstreamException("down"), 502, "UPSTREAM_ERROR"),
            )
    }
}
