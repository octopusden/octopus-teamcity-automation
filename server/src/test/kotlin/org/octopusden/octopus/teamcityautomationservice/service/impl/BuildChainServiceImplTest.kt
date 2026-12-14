package org.octopusden.octopus.teamcityautomationservice.service.impl

import feign.FeignException
import feign.Request
import feign.Response
import feign.RetryableException
import feign.Util
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainConfig
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainCreator
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainRequest
import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainResult
import org.octopusden.octopus.automation.teamcity.buildchain.ExtraStage
import org.octopusden.octopus.automation.teamcity.buildchain.UnsupportedBuildSystemException
import org.octopusden.octopus.automation.teamcity.buildchain.UnsupportedVcsTypeException
import org.octopusden.octopus.components.registry.core.dto.BuildSystem
import org.octopusden.octopus.infrastructure.teamcity.client.ConfigurationType
import org.octopusden.octopus.infrastructure.teamcity.client.TeamcityClient
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityBuildType
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityBuildTypes
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProject
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProjects
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProperty
import org.octopusden.octopus.infrastructure.teamcity.client.dto.locator.ProjectLocator
import org.octopusden.octopus.infrastructure.teamcity.client.dto.locator.PropertyLocator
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
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UnsupportedComponentException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.UpstreamException
import org.octopusden.octopus.teamcityautomationservice.client.common.exception.ValidationException
import org.octopusden.octopus.teamcityautomationservice.config.BuildChainsProperties
import org.octopusden.octopus.teamcityautomationservice.config.ComponentsRegistryProperties
import org.octopusden.octopus.teamcityautomationservice.config.TeamcityProperties
import java.util.UUID
import org.octopusden.octopus.automation.teamcity.buildchain.StageCheckout as CoreStageCheckout
import org.octopusden.octopus.components.registry.core.exceptions.NotFoundException as RegistryNotFoundException
import org.octopusden.octopus.infrastructure.teamcity.client.dto.TeamcityProperties as ProjectParameters

@Suppress("LargeClass") // one test class per service, and every behaviour of the service is covered here
class BuildChainServiceImplTest {
    private val teamcityClient = mock<TeamcityClient>()
    private val creator = mock<BuildChainCreator>()
    private val service = serviceAllowing()

    private fun serviceAllowing(
        parents: List<String> = listOf(PARENT),
        templates: List<String> = listOf("UatTemplate"),
    ) = BuildChainServiceImpl(
        teamcityClient,
        creator,
        BuildChainConfig(),
        BuildChainsProperties(allowedParentProjects = parents, allowedTemplates = templates),
        TEAMCITY_PROPERTIES,
        REGISTRY_PROPERTIES,
    )

    @Test
    fun createsChainWithTheRequestInputs() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        val dto = service.createBuildChain(REQUEST)

        assertEquals(
            BuildChainDTO(PROJECT_ID, "${PROJECT_ID}_10", "${PROJECT_ID}_20", null, "${PROJECT_ID}_40"),
            dto,
        )
        verify(creator).create(
            eq(
                BuildChainRequest(
                    PARENT,
                    COMPONENT,
                    "1.0",
                    createChecklist = false,
                    createRcForce = true,
                    projectId = FIXED_PROJECT_ID,
                    projectName = "$COMPONENT 1.0",
                ),
            ),
            eq(parent()),
            any(),
        )
        verify(teamcityClient).getProject(any<ProjectLocator>())
    }

    @Test
    fun passesTheBranchSpecAndTheStagesAndReturnsTheirIds() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn
            RESULT.copy(extraStageBuildTypeIds = listOf("${PROJECT_ID}_15", "${PROJECT_ID}_50"))
        val order = listOf("COMPILE", "UAT", "Deploy", "RC", "RELEASE")

        val dto = service.createBuildChain(
            REQUEST.copy(
                branchSpec = "+:refs/heads/*",
                extraStages = listOf(
                    ExtraStageDTO("UAT", "UatTemplate", StageCheckout.COMPILE, mapOf("COMPILE" to listOf("BUILD_VERSION"))),
                    ExtraStageDTO("Deploy"),
                ),
                stageOrder = order,
            ),
        )

        assertEquals(listOf("${PROJECT_ID}_15", "${PROJECT_ID}_50"), dto.extraStageBuildTypeIds)
        verify(creator).create(
            eq(
                BuildChainRequest(
                    PARENT,
                    COMPONENT,
                    "1.0",
                    createChecklist = false,
                    createRcForce = true,
                    projectId = FIXED_PROJECT_ID,
                    projectName = "$COMPONENT 1.0",
                    branchSpec = "+:refs/heads/*",
                    extraStages = listOf(
                        ExtraStage("UAT", "UatTemplate", CoreStageCheckout.COMPILE, mapOf("COMPILE" to listOf("BUILD_VERSION"))),
                        ExtraStage("Deploy"),
                    ),
                    stageOrder = order,
                ),
            ),
            eq(parent()),
            any(),
        )
    }

    @Test
    fun rejectsInvalidStageOrderBeforeCallingAnything() {
        val e = assertThrows<ValidationException> {
            service.createBuildChain(REQUEST.copy(stageOrder = listOf("COMPILE", "RELEASE", "RC")))
        }

        assertEquals("stageOrder has RELEASE before RC", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun rejectsStageAfterReleaseBeforeCallingAnything() {
        val e = assertThrows<ValidationException> {
            service.createBuildChain(
                REQUEST.copy(
                    extraStages = listOf(ExtraStageDTO("Deploy")),
                    stageOrder = listOf("COMPILE", "RC", "RELEASE", "Deploy"),
                ),
            )
        }

        assertEquals("extra stage 'Deploy' is after RELEASE; stages after RELEASE are not supported yet", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun rejectsInvalidParameterNameBeforeCallingAnything() {
        val e = assertThrows<ValidationException> {
            service.createBuildChain(
                REQUEST.copy(extraStages = listOf(ExtraStageDTO("UAT", parametersFrom = mapOf("COMPILE" to listOf("A B"))))),
            )
        }

        assertEquals("extra stage 'UAT' takes parameter 'A B', which is not letters, digits, '.', '_' or '-'", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun rejectsComponentWithLocatorCharactersBeforeCallingAnything() {
        listOf("billing,x", "billing(x", "billing)", "billing:x").forEach { component ->
            val e = assertThrows<ValidationException> { service.createBuildChain(REQUEST.copy(component = component)) }

            assertEquals("component: must not contain ',', '(', ')' or ':'", e.message)
        }
        verifyNoInteractions(teamcityClient, creator)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Parent,x", "Parent-1", "Parent 1"])
    fun rejectsParentProjectIdThatIsNotAProjectIdBeforeCallingAnything(parentProjectId: String) {
        val e = assertThrows<ValidationException> { service.createBuildChain(REQUEST.copy(parentProjectId = parentProjectId)) }

        assertEquals("parentProjectId: must contain only letters, digits and '_'", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun acceptsComponentNameWithDashUnderscoreDotAndSpace() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST.copy(component = "my-comp_1.x y"))

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun refusesAParentThatIsNotAllowedBeforeReadingAnything() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(any(), any())) doReturn TeamcityProjects(projects = emptyList())

        val e = assertThrows<ForbiddenException> { service.createBuildChain(REQUEST.copy(parentProjectId = "Other")) }

        assertEquals("Chains may not be created under project 'Other'", e.message)
        verify(teamcityClient, never()).getProject(any<ProjectLocator>())
        verifyNoInteractions(creator)
    }

    @Test
    fun allowsAListedParentWithoutAskingTeamcity() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        verify(teamcityClient, never()).getProjectsWithLocatorAndFields(
            argThat { affectedProject != null },
            any(),
        )
    }

    @Test
    fun allowsAParentBelowAListedProject() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT
        val locator = argumentCaptor<ProjectLocator>()
        whenever(teamcityClient.getProjectsWithLocatorAndFields(locator.capture(), eq("project(id,name,href,webUrl)"))) doReturn
            TeamcityProjects(projects = listOf(TeamcityProject("Deep", "Deep", href = "", webUrl = "")))

        serviceAllowing(parents = listOf("Root")).createBuildChain(REQUEST)

        assertEquals(PARENT, locator.firstValue.id)
        assertEquals("Root", locator.firstValue.affectedProject!!.id)
        verify(creator).create(any(), any(), any())
    }

    @Test
    fun refusesAParentBelowNoListedProject() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(any(), any())) doReturn TeamcityProjects(projects = emptyList())

        val e = assertThrows<ForbiddenException> {
            serviceAllowing(parents = listOf("Root")).createBuildChain(REQUEST)
        }

        assertEquals("Chains may not be created under project '$PARENT'", e.message)
        verifyNoInteractions(creator)
    }

    @Test
    fun allowsAParentBelowTheSecondListedProject() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT
        whenever(
            teamcityClient.getProjectsWithLocatorAndFields(argThat { affectedProject?.id == "First" }, eq("project(id,name,href,webUrl)")),
        ) doReturn TeamcityProjects(projects = emptyList())
        whenever(
            teamcityClient.getProjectsWithLocatorAndFields(argThat { affectedProject?.id == "Second" }, eq("project(id,name,href,webUrl)")),
        ) doReturn TeamcityProjects(projects = listOf(TeamcityProject(PARENT, PARENT, href = "", webUrl = "")))

        serviceAllowing(parents = listOf("First", "Second")).createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun skipsAListedProjectThatDoesNotExistInTeamcity() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT
        whenever(
            teamcityClient.getProjectsWithLocatorAndFields(argThat { affectedProject?.id == "Typo" }, eq("project(id,name,href,webUrl)")),
        ) doThrow feignException(404)
        whenever(
            teamcityClient.getProjectsWithLocatorAndFields(argThat { affectedProject?.id == "Second" }, eq("project(id,name,href,webUrl)")),
        ) doReturn TeamcityProjects(projects = listOf(TeamcityProject(PARENT, PARENT, href = "", webUrl = "")))

        serviceAllowing(parents = listOf("Typo", "Second")).createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun refusesAParentWhenTheOnlyListedProjectDoesNotExist() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(any(), any())) doThrow feignException(404)

        val e = assertThrows<ForbiddenException> { serviceAllowing(parents = listOf("Typo")).createBuildChain(REQUEST) }

        assertEquals("Chains may not be created under project '$PARENT'", e.message)
        verifyNoInteractions(creator)
    }

    @Test
    fun mapsFailedParentCheckToUpstream() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(any(), any())) doThrow feignException(500)

        val e = assertThrows<UpstreamException> { serviceAllowing(parents = listOf("Root")).createBuildChain(REQUEST) }

        assertEquals("TeamCity answered HTTP 500", e.message)
        verifyNoInteractions(creator)
    }

    @Test
    fun allowsNoParentWhenNoneIsConfigured() {
        assertThrows<ForbiddenException> { serviceAllowing(parents = emptyList()).createBuildChain(REQUEST) }

        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun refusesATemplateThatIsNotAllowedBeforeReadingAnything() {
        val e = assertThrows<ForbiddenException> {
            service.createBuildChain(REQUEST.copy(extraStages = listOf(ExtraStageDTO("UAT", "OtherTemplate"))))
        }

        assertEquals("Template 'OtherTemplate' may not be used by an extra stage", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun allowsATemplateOfTheServicesOwnConfigWithoutListingIt() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        serviceAllowing(templates = emptyList())
            .createBuildChain(REQUEST.copy(extraStages = listOf(ExtraStageDTO("Again", BuildChainConfig.DEFAULT_RELEASE_TEMPLATE))))

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun refusesExistingProjectBeforeCreatingAnything() {
        givenParent(TeamcityProject(PROJECT_ID, "$COMPONENT 1.0", href = "", webUrl = ""))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals(PROJECT_ID, e.projectId)
        assertTrue(e.message!!.contains("A project named '$COMPONENT 1.0' already exists under '$PARENT' as '$PROJECT_ID'"))
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun aSiblingNamedOnlyAfterTheComponentWithAnotherValidVersionDoesNotBlockANewVersionLine() {
        givenParent()
        givenSiblingFinds(sibling("Old_Sibling", version = "2.0"))
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun refusesASiblingNamedOnlyAfterTheComponentWithoutOwnVersion() {
        givenParent()
        givenSiblingFinds(sibling("Old_Sibling", version = null))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals("Old_Sibling", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
        assertTrue(e.message!!.contains("without a usable PROJECT_VERSION"))
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun refusesASiblingNamedOnlyAfterTheComponentWithOnlyAnInheritedVersion() {
        givenParent()
        givenSiblingFinds(sibling("Old_Sibling", version = "2.0", versionInherited = true))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals("Old_Sibling", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun refusesASiblingNamedOnlyAfterTheComponentWithAVersionThatIsNotAMinorVersion() {
        givenParent()
        givenSiblingFinds(sibling("Old_Sibling", version = "1.0.*"))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals("Old_Sibling", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun refusesASiblingNamedOnlyAfterTheComponentWithTheSameVersion() {
        givenParent()
        givenSiblingFinds(sibling("Old_Sibling", version = "1.0"))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals("Old_Sibling", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
        assertFalse(e.message!!.contains("without a usable"))
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun ignoresAProjectWithAnotherNameOrParentFromTheSiblingSearch() {
        givenParent()
        givenSiblingFinds(
            sibling("Other_Name", version = null, name = "$COMPONENT 2.0"),
            sibling("Other_Parent", version = null, parentProjectId = "Elsewhere"),
        )
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
        val locator = argumentCaptor<ProjectLocator>()
        verify(teamcityClient, times(3)).getProjectsWithLocatorAndFields(locator.capture(), any())
        val search = locator.allValues.single { it.name != null }
        assertEquals(COMPONENT, search.name)
        assertEquals(PARENT, search.parentProject!!.id)
    }

    @Test
    fun mapsFailedSiblingSearchToUpstream() {
        givenParent()
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.sibling(), any())) doThrow feignException(500)

        assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun refusesProjectAtTheFixedIdBeforeCreatingAnything() {
        givenParent()
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doReturn
            TeamcityProjects(projects = listOf(TeamcityProject(FIXED_PROJECT_ID, COMPONENT, href = "", webUrl = "")))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals(FIXED_PROJECT_ID, e.projectId)
        assertEquals(ConflictReason.FIXED_ID_TAKEN, e.reason)
        assertTrue(e.message!!.contains(FIXED_PROJECT_ID))
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun refusesOlderChainBeforeCreatingAnything() {
        givenParent()
        givenSearchFinds(olderChain("Old_1"), olderChain("Old_2"))

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals("Old_1", e.projectId)
        assertEquals(ConflictReason.OLDER_CHAIN, e.reason)
        assertTrue(e.message!!.contains("Old_1"))
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun doesNotTakeInheritedParametersForAnOlderChain() {
        givenParent()
        givenSearchFinds(
            olderChain("Inherited_Name", nameInherited = true),
            olderChain("Inherited_Version", versionInherited = true),
        )
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun doesNotTakeAnotherMinorVersionForAnOlderChain() {
        givenParent()
        givenSearchFinds(olderChain("Other_Version", version = "2.0"))
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        verify(creator).create(any(), any(), any())
    }

    @Test
    fun searchesOlderChainsByTheComponentNameOnly() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doReturn RESULT

        service.createBuildChain(REQUEST)

        val locator = argumentCaptor<ProjectLocator>()
        val fields = argumentCaptor<String>()
        // By the fixed id, for the older chains and for the sibling named after the component.
        verify(teamcityClient, times(3)).getProjectsWithLocatorAndFields(locator.capture(), fields.capture())
        val search = locator.allValues.single { it.id == null && it.name == null }
        assertEquals(listOf("COMPONENT_NAME" to COMPONENT), search.parameter!!.map { it.name to it.value })
        assertTrue(search.parameter!!.all { it.matchType == PropertyLocator.MatchType.EQUALS })
        assertEquals(
            listOf("project(id,name,href,webUrl,parentProjectId,parameters(property(name,value,inherited)))"),
            fields.allValues.distinct(),
        )
    }

    @Test
    fun mapsFailedOlderChainSearchToUpstream() {
        givenParent()
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.search(), any())) doThrow feignException(500)

        val e = assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        assertEquals("TeamCity answered HTTP 500", e.message)
        verify(creator, never()).create(any(), any(), any())
    }

    @Test
    fun rejectsUntrimmedValueBeforeCallingTeamcity() {
        val e = assertThrows<ValidationException> { service.createBuildChain(REQUEST.copy(component = "component ")) }

        assertEquals("componentName has leading or trailing whitespace: 'component '", e.message)
        verify(teamcityClient, never()).getProject(any<ProjectLocator>())
    }

    @ParameterizedTest
    @ValueSource(strings = ["1_2", "1-2", "1 2", "1.0/", "1.é"])
    fun rejectsMinorVersionThatCannotMapOneToOneBeforeCallingAnything(minorVersion: String) {
        val e = assertThrows<ValidationException> { service.createBuildChain(REQUEST.copy(minorVersion = minorVersion)) }

        assertEquals("minorVersion: must contain only letters, digits and '.'", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun mapsMissingParentToNotFound() {
        whenever(teamcityClient.getProject(any<ProjectLocator>())) doThrow feignException(404)

        val e = assertThrows<NotFoundException> { service.createBuildChain(REQUEST) }

        assertEquals("TeamCity project '$PARENT' not found", e.message)
    }

    @Test
    fun mapsRejectedServiceAccountToUpstreamWithoutTheAccount() {
        whenever(teamcityClient.getProject(any<ProjectLocator>())) doThrow feignException(401)

        val e = assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        assertEquals("The service's TeamCity account was rejected by TeamCity", e.message)
        assertFalse(e.message!!.contains(USERNAME))
        assertFalse(e.message!!.contains(PASSWORD))
    }

    @Test
    fun mapsMissingPermissionToForbiddenNamingTheParentProject() {
        whenever(teamcityClient.getProject(any<ProjectLocator>())) doThrow feignException(403)

        val e = assertThrows<ForbiddenException> { service.createBuildChain(REQUEST) }

        assertEquals("The service's TeamCity account has no permission for this operation under project '$PARENT'", e.message)
        assertFalse(e.message!!.contains(USERNAME))
    }

    @Test
    fun mapsUnreachableTeamcityToUpstream() {
        whenever(teamcityClient.getProject(any<ProjectLocator>())) doThrow
            RetryableException(-1, "Connection refused", Request.HttpMethod.GET, null as Long?, REQUEST_TO_TEAMCITY)

        val e = assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        assertEquals("TeamCity is not reachable", e.message)
    }

    @Test
    fun mapsUnsupportedComponentTo422Exception() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow UnsupportedBuildSystemException(BuildSystem.NOT_SUPPORTED)

        val e = assertThrows<UnsupportedComponentException> { service.createBuildChain(REQUEST) }

        assertEquals("Unsupported build system: NOT_SUPPORTED", e.message)
    }

    @Test
    fun mapsUnsupportedVcsToUnsupportedComponent() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow UnsupportedVcsTypeException("MERCURIAL is not supported")

        assertThrows<UnsupportedComponentException> { service.createBuildChain(REQUEST) }
    }

    @Test
    fun mapsMissingComponentToNotFound() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow RegistryNotFoundException("Component 'component' is not found")

        val e = assertThrows<NotFoundException> { service.createBuildChain(REQUEST) }

        assertEquals("Component 'component' is not found", e.message)
    }

    @Test
    fun namesTheServerThatFailedBeforeCreation() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow feignException(500, "$REGISTRY_URL/rest/api/2/components/component")

        val e = assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        assertEquals("Components Registry answered HTTP 500", e.message)
    }

    @Test
    fun reportsWhatWasCreatedWhenFailingAfterCreation() {
        val failure = feignException(404)
        givenParent()
        givenCreatorFailsAfterCreating(failure)
        whenever(teamcityClient.getBuildTypes(ProjectLocatorMatcher.withId(PROJECT_ID))) doReturn
            TeamcityBuildTypes(listOf(TeamcityBuildType("${PROJECT_ID}_10")))

        val e = assertThrows<PartiallyCreatedException> { service.createBuildChain(REQUEST) }

        assertEquals(PROJECT_ID, e.projectId)
        assertEquals(listOf("${PROJECT_ID}_10"), e.buildTypeIds)
        assertSame(failure, e.cause)
        assertTrue(e.message!!.contains("TeamCity answered HTTP 404"))
    }

    @Test
    fun reportsTheCreatedProjectEvenWhenItsBuildTypesCannotBeListed() {
        val failure = IllegalStateException("boom")
        givenParent()
        givenCreatorFailsAfterCreating(failure)
        whenever(teamcityClient.getBuildTypes(ProjectLocatorMatcher.withId(PROJECT_ID))) doThrow feignException(500)

        val e = assertThrows<PartiallyCreatedException> { service.createBuildChain(REQUEST) }

        assertEquals(PROJECT_ID, e.projectId)
        assertEquals(emptyList<String>(), e.buildTypeIds)
        assertTrue(e.message!!.contains("could not be listed"))
    }

    @Test
    fun keepsTheFailureWhenNothingWasCreated() {
        val failure = IllegalStateException("boom")
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow failure

        val e = assertThrows<IllegalStateException> { service.createBuildChain(REQUEST) }

        assertSame(failure, e)
        verify(teamcityClient).getProject(any<ProjectLocator>())
    }

    @Test
    fun doesNotClaimAProjectAnotherRequestCreated() {
        givenParent()
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any()))
            .thenThrow(feignException(404))
            .thenReturn(TeamcityProjects(projects = listOf(TeamcityProject(FIXED_PROJECT_ID, COMPONENT, href = "", webUrl = ""))))
        whenever(creator.create(any(), any(), any())) doThrow feignException(400, "$TEAMCITY_URL/app/rest/projects")

        val e = assertThrows<AlreadyExistsException> { service.createBuildChain(REQUEST) }

        assertEquals(FIXED_PROJECT_ID, e.projectId)
        assertEquals(ConflictReason.FIXED_ID_TAKEN, e.reason)
        assertTrue(e.message!!.contains("by another request"))
    }

    @Test
    fun doesNotBlameTeamcityCredentialsForARegistryRejection() {
        givenParent()
        whenever(creator.create(any(), any(), any())) doThrow feignException(401, "$REGISTRY_URL/rest/api/2/components/component")

        val e = assertThrows<UpstreamException> { service.createBuildChain(REQUEST) }

        assertEquals("Components Registry answered HTTP 401", e.message)
    }

    @Test
    fun attributesAFailureToTheMoreSpecificServerUnderTheSameHost() {
        val nested = BuildChainServiceImpl(
            teamcityClient,
            creator,
            BuildChainConfig(),
            BuildChainsProperties(allowedParentProjects = listOf(PARENT)),
            TeamcityProperties("http://host/teamcity", USERNAME, PASSWORD),
            ComponentsRegistryProperties("http://host"),
        )
        whenever(teamcityClient.getProject(any<ProjectLocator>())) doThrow feignException(500, "http://host/teamcity/app/rest/projects")

        val e = assertThrows<UpstreamException> { nested.createBuildChain(REQUEST) }

        assertEquals("TeamCity answered HTTP 500", e.message)
    }

    @Test
    fun writesTheFiveParametersIncompleteWhenTheProjectIsCreatedAndOnlyTheCompleteStateLast() {
        givenParent()
        givenCreatorCreatesTheProjectAndReturns(RESULT)

        service.createBuildChain(REQUEST)

        inOrder(teamcityClient) {
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, "octopus.provisioning.componentId", "$COMPONENT_ID")
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, "octopus.provisioning.minorVersion", "1.0")
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, "octopus.provisioning.parentProjectId", PARENT)
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, "octopus.provisioning.configuration", "test@1")
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, STATE, "incomplete")
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, STATE, "complete")
        }
        verify(teamcityClient, times(6)).setParameter(any(), any(), any(), any())
    }

    @Test
    fun reportsTheProjectWhenTheCompleteStateCannotBeWritten() {
        val failure = feignException(500)
        givenParent()
        givenCreatorCreatesTheProjectAndReturns(RESULT)
        whenever(teamcityClient.setParameter(ConfigurationType.PROJECT, PROJECT_ID, STATE, "complete")) doThrow failure

        val e = assertThrows<PartiallyCreatedException> { service.createBuildChain(REQUEST) }

        assertEquals(PROJECT_ID, e.projectId)
        assertSame(failure, e.cause)
    }

    @Test
    fun readsAbsentWithoutOlderChains() {
        givenNothingAtTheFixedId()

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainStateDTO(FIXED_PROJECT_ID, BuildChainState.ABSENT), state)
        assertOnlyRead()
    }

    @Test
    fun readsAbsentListingEveryOlderChainWithItsParent() {
        givenNothingAtTheFixedId()
        givenSearchFinds(
            olderChain("Old_1", parentProjectId = "Parent_1"),
            olderChain("Old_2", parentProjectId = "Parent_2"),
            olderChain("Inherited_Name", nameInherited = true),
        )

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainState.ABSENT, state.state)
        assertEquals(listOf(OlderChainDTO("Old_1", "Parent_1"), OlderChainDTO("Old_2", "Parent_2")), state.olderChains)
        assertOnlyRead()
    }

    @Test
    fun readsAbsentListingASiblingNamedAfterTheComponent() {
        givenNothingAtTheFixedId()
        givenSiblingFinds(sibling("Old_Sibling", version = null))

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(listOf(OlderChainDTO("Old_Sibling", PARENT)), state.olderChains)
        assertOnlyRead()
    }

    @Test
    fun readsAbsentListingASiblingOnlyOnceWhenTheSearchByParameterFoundItToo() {
        givenNothingAtTheFixedId()
        givenSearchFinds(olderChain("Old_Sibling", parentProjectId = PARENT))
        givenSiblingFinds(sibling("Old_Sibling", version = "1.0"))

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(listOf(OlderChainDTO("Old_Sibling", PARENT)), state.olderChains)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Parent-1", "Parent 1", "Parent.1", "Pärent"])
    fun rejectsAParentProjectIdThatIsNotAProjectIdBeforeCallingAnything(parentProjectId: String) {
        val e = assertThrows<ValidationException> { service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, parentProjectId) }

        assertEquals("parentProjectId: must contain only letters, digits and '_'", e.message)
        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun readsAbsentWhenTheLocatorFindsNoProject() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doReturn
            TeamcityProjects(projects = emptyList())
        givenSearchFinds()
        givenSiblingFinds()

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainStateDTO(FIXED_PROJECT_ID, BuildChainState.ABSENT), state)
    }

    @Test
    fun readsIncompleteWithoutAMarkerWhenTheProjectHasNoParameters() {
        givenProjectAtTheFixedId(PARENT)

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainStateDTO(FIXED_PROJECT_ID, BuildChainState.INCOMPLETE, PARENT), state)
        assertOnlyRead()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "octopus.provisioning.componentId",
            "octopus.provisioning.minorVersion",
            "octopus.provisioning.parentProjectId",
            "octopus.provisioning.configuration",
        ],
    )
    fun readsIncompleteWithoutAMarkerWhenAnIdentityValueIsMissingOrOnlyInherited(name: String) {
        givenProjectAtTheFixedId(PARENT, *markerParameters(without = name))
        assertIncompleteWithoutMarker()

        givenProjectAtTheFixedId(PARENT, *markerParameters(inherited = name))
        assertIncompleteWithoutMarker()
    }

    @Test
    fun readsIncompleteWhenTheComponentIdIsNotAUuid() {
        givenProjectAtTheFixedId(
            PARENT,
            *markerParameters(without = "octopus.provisioning.componentId"),
            TeamcityProperty("octopus.provisioning.componentId", "not-a-uuid", false, null),
        )

        assertIncompleteWithoutMarker()
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["incomplete", "other"])
    fun readsIncompleteWithTheMarkerWhenTheStateIsNotComplete(state: String?) {
        givenProjectAtTheFixedId(PARENT, *markerParameters(state = state))

        val result = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainState.INCOMPLETE, result.state)
        assertEquals(PARENT, result.parentProjectId)
        assertEquals(BuildChainMarkerDTO(COMPONENT_ID, "1.0", PARENT, "test@1"), result.marker)
        assertEquals(emptyList<OlderChainDTO>(), result.olderChains)
        assertOnlyRead()
    }

    @Test
    fun readsIncompleteWhenTheCompleteStateIsOnlyInherited() {
        givenProjectAtTheFixedId(PARENT, *markerParameters(inherited = STATE))

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainState.INCOMPLETE, state.state)
        assertEquals(BuildChainMarkerDTO(COMPONENT_ID, "1.0", PARENT, "test@1"), state.marker)
    }

    @Test
    fun readsCompleteWithTheMarkerMapped() {
        givenProjectAtTheFixedId(PARENT, *markerParameters())

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(
            BuildChainStateDTO(
                FIXED_PROJECT_ID,
                BuildChainState.COMPLETE,
                PARENT,
                BuildChainMarkerDTO(COMPONENT_ID, "1.0", PARENT, "test@1"),
            ),
            state,
        )
        // A project at the fixed id is not searched for older chains.
        verify(teamcityClient, never()).getProjectsWithLocatorAndFields(ProjectLocatorMatcher.search(), any())
        assertOnlyRead()
    }

    @Test
    fun readsTheActualParentOfAMovedProject() {
        givenProjectAtTheFixedId("Moved_To", *markerParameters())

        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals("Moved_To", state.parentProjectId)
        assertEquals(PARENT, state.marker!!.parentProjectId)
    }

    @Test
    fun rejectsComponentWithLocatorCharactersWhenReadingBeforeCallingAnything() {
        assertThrows<ValidationException> { service.getBuildChainState(COMPONENT_ID, "1.0", "billing,x", PARENT) }

        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun rejectsMinorVersionThatCannotMapOneToOneWhenReadingBeforeCallingAnything() {
        assertThrows<ValidationException> { service.getBuildChainState(COMPONENT_ID, "1_0", COMPONENT, PARENT) }

        verifyNoInteractions(teamcityClient, creator)
    }

    @Test
    fun mapsMissingPermissionWhenReadingToForbiddenWithoutAParent() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doThrow
            feignException(403)

        val e = assertThrows<ForbiddenException> { service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT) }

        assertEquals("The service's TeamCity account has no permission for this operation", e.message)
    }

    @Test
    fun mapsUnreachableTeamcityWhenReadingToUpstream() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doThrow
            feignException(500)

        val e = assertThrows<UpstreamException> { service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT) }

        assertEquals("TeamCity answered HTTP 500", e.message)
    }

    private fun givenNothingAtTheFixedId() {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doThrow
            feignException(404)
        givenSearchFinds()
        givenSiblingFinds()
    }

    private fun givenProjectAtTheFixedId(
        parentProjectId: String,
        vararg parameters: TeamcityProperty,
    ) {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doReturn
            TeamcityProjects(
                projects = listOf(
                    TeamcityProject(
                        FIXED_PROJECT_ID,
                        COMPONENT,
                        parentProjectId,
                        href = "",
                        webUrl = "",
                        parameters = ProjectParameters(parameters.toList()),
                    ),
                ),
            )
    }

    /** The five parameters of a chain, set by the project itself unless named in [inherited]. */
    private fun markerParameters(
        state: String? = "complete",
        without: String? = null,
        inherited: String? = null,
    ) = mapOf(
        "octopus.provisioning.componentId" to COMPONENT_ID.toString(),
        "octopus.provisioning.minorVersion" to "1.0",
        "octopus.provisioning.parentProjectId" to PARENT,
        "octopus.provisioning.configuration" to "test@1",
        STATE to state,
    ).filter { it.value != null && it.key != without }
        .map { TeamcityProperty(it.key, it.value, it.key == inherited, null) }
        .toTypedArray()

    private fun assertIncompleteWithoutMarker() {
        val state = service.getBuildChainState(COMPONENT_ID, "1.0", COMPONENT, PARENT)

        assertEquals(BuildChainState.INCOMPLETE, state.state)
        assertNull(state.marker)
    }

    /** Reading the state changes nothing in TeamCity. */
    private fun assertOnlyRead() {
        verify(teamcityClient, never()).setParameter(any(), any(), any(), any())
        verifyNoInteractions(creator)
    }

    /** The creator reports the project, and by then the incomplete marker must be written: nothing else exists yet. */
    private fun givenCreatorCreatesTheProjectAndReturns(result: BuildChainResult) {
        whenever(creator.create(any(), any(), any())).thenAnswer { invocation ->
            invocation.getArgument<(TeamcityProject) -> Unit>(2)(TeamcityProject(PROJECT_ID, COMPONENT, href = "", webUrl = ""))
            verify(teamcityClient).setParameter(ConfigurationType.PROJECT, PROJECT_ID, STATE, "incomplete")
            result
        }
    }

    private fun givenCreatorFailsAfterCreating(failure: Exception) {
        whenever(creator.create(any(), any(), any())).thenAnswer { invocation ->
            invocation.getArgument<(TeamcityProject) -> Unit>(2)(TeamcityProject(PROJECT_ID, COMPONENT, href = "", webUrl = ""))
            throw failure
        }
    }

    /** The parent exists with these children, and nothing is at the fixed id or matches an older chain. */
    private fun givenParent(vararg children: TeamcityProject) {
        whenever(teamcityClient.getProject(ProjectLocatorMatcher.withId(PARENT))) doReturn parent(*children)
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.withId(FIXED_PROJECT_ID), any())) doThrow
            feignException(404)
        givenSearchFinds()
        givenSiblingFinds()
    }

    private fun givenSiblingFinds(vararg projects: TeamcityProject) {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.sibling(), any())) doReturn
            TeamcityProjects(projects = projects.toList())
    }

    /** A project under the parent named after the component alone; [version] null means it has no PROJECT_VERSION. */
    private fun sibling(
        id: String,
        version: String?,
        versionInherited: Boolean = false,
        name: String = COMPONENT,
        parentProjectId: String = PARENT,
    ) = TeamcityProject(
        id,
        name,
        parentProjectId,
        href = "",
        webUrl = "",
        parameters = ProjectParameters(listOfNotNull(version?.let { TeamcityProperty("PROJECT_VERSION", it, versionInherited, null) })),
    )

    private fun givenSearchFinds(vararg projects: TeamcityProject) {
        whenever(teamcityClient.getProjectsWithLocatorAndFields(ProjectLocatorMatcher.search(), any())) doReturn
            TeamcityProjects(projects = projects.toList())
    }

    private fun olderChain(
        id: String,
        nameInherited: Boolean = false,
        versionInherited: Boolean = false,
        parentProjectId: String? = null,
        version: String = "1.0",
    ) = TeamcityProject(
        id,
        id,
        parentProjectId,
        href = "",
        webUrl = "",
        parameters = ProjectParameters(
            listOf(
                TeamcityProperty("COMPONENT_NAME", COMPONENT, nameInherited, null),
                TeamcityProperty("PROJECT_VERSION", version, versionInherited, null),
            ),
        ),
    )

    private fun parent(vararg children: TeamcityProject) =
        TeamcityProject(PARENT, PARENT, href = "", webUrl = "", projects = TeamcityProjects(projects = children.toList()))

    private fun feignException(
        status: Int,
        url: String = "$TEAMCITY_URL/app/rest/projects/id:$PARENT",
    ) = FeignException.errorStatus(
        "TeamcityClient#getProject(ProjectLocator)",
        Response
            .builder()
            .status(status)
            .reason("status $status")
            .headers(emptyMap())
            .request(Request.create(Request.HttpMethod.GET, url, emptyMap(), null, Util.UTF_8, null))
            .build(),
    )

    /** ProjectLocator has no equals, so match the locator by its id. */
    private object ProjectLocatorMatcher {
        fun withId(id: String): ProjectLocator = org.mockito.kotlin.argThat { this.id == id }

        /** The search for older chains, as opposed to the read by id. */
        fun search(): ProjectLocator = org.mockito.kotlin.argThat { this.id == null && this.name == null }

        /** The search for a sibling named after the component, under the parent. */
        fun sibling(): ProjectLocator = org.mockito.kotlin.argThat { this.name != null }
    }

    companion object {
        private const val TEAMCITY_URL = "http://teamcity:8111"
        private const val REGISTRY_URL = "http://components-registry:4567"
        private const val PARENT = "Parent"
        private const val COMPONENT = "component"
        private const val PROJECT_ID = "Parent_Component"
        private val COMPONENT_ID = UUID.fromString("0b9c6c1e-3f4a-4d2b-8e57-6a1d2c3b4e5f")
        private const val FIXED_PROJECT_ID = "C_0b9c6c1e3f4a4d2b8e576a1d2c3b4e5f_1_0"

        private const val STATE = "octopus.provisioning.state"

        private const val USERNAME = "service-account"

        // Generated per run: no credential, not even a dummy one, is written in the sources.
        private val PASSWORD = UUID.randomUUID().toString()
        private val TEAMCITY_PROPERTIES = TeamcityProperties(TEAMCITY_URL, USERNAME, PASSWORD)
        private val REGISTRY_PROPERTIES = ComponentsRegistryProperties(REGISTRY_URL)

        private val REQUEST = CreateBuildChainRequest(
            parentProjectId = PARENT,
            component = COMPONENT,
            minorVersion = "1.0",
            componentId = COMPONENT_ID,
            provisioningConfiguration = "test@1",
            createChecklist = false,
            createRcForce = true,
        )
        private val RESULT = BuildChainResult(PROJECT_ID, "${PROJECT_ID}_10", "${PROJECT_ID}_20", null, "${PROJECT_ID}_40")
        private val REQUEST_TO_TEAMCITY =
            Request.create(Request.HttpMethod.GET, "$TEAMCITY_URL/app/rest/projects", emptyMap(), null, Util.UTF_8, null)
    }
}
