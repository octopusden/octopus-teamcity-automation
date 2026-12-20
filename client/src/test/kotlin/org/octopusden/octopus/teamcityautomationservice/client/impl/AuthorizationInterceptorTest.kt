package org.octopusden.octopus.teamcityautomationservice.client.impl

import feign.RequestTemplate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.Base64

class AuthorizationInterceptorTest {
    private var token: String? = null
    private var credentials: String? = null
    private val interceptor = AuthorizationInterceptor({ token }, { credentials })

    private fun authorization(template: RequestTemplate) = template.headers()["Authorization"]?.toList()

    private fun basic(value: String) = "Basic " + Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun assertRejected(template: RequestTemplate) {
        val e = assertThrows(IllegalArgumentException::class.java) { interceptor.apply(template) }
        assertEquals("Bearer token or basic credentials must be provided", e.message)
    }

    @Test
    fun theTokenWinsOverTheCredentials() {
        token = "tok"
        credentials = "user:pass"
        val template = RequestTemplate()
        interceptor.apply(template)
        assertEquals(listOf("Bearer tok"), authorization(template))
    }

    @Test
    fun theCredentialsAreUsedWhenThereIsNoToken() {
        credentials = "user:pass"
        val template = RequestTemplate()
        interceptor.apply(template)
        assertEquals(listOf("Basic dXNlcjpwYXNz"), authorization(template))
    }

    @Test
    fun aBlankTokenFallsBackToTheCredentials() {
        token = "  "
        credentials = "user:pass"
        val template = RequestTemplate()
        interceptor.apply(template)
        assertEquals(listOf(basic("user:pass")), authorization(template))
    }

    @Test
    fun failsWithoutATokenAndCredentials() {
        assertRejected(RequestTemplate())
    }

    @Test
    fun failsWithBlankCredentials() {
        credentials = " "
        assertRejected(RequestTemplate())
    }

    @Test
    fun failsWithColonOnlyCredentials() {
        credentials = ":"
        assertRejected(RequestTemplate())
    }

    @Test
    fun aRetryOnTheSameTemplateSendsOnlyTheLatestToken() {
        token = "first"
        val template = RequestTemplate()
        interceptor.apply(template)
        token = "second"
        interceptor.apply(template)
        assertEquals(listOf("Bearer second"), authorization(template))
    }

    @Test
    fun aRetryThatSwitchesFromTheTokenToTheCredentialsSendsOnlyTheCredentials() {
        token = "first"
        credentials = "user:pass"
        val template = RequestTemplate()
        interceptor.apply(template)
        token = null
        interceptor.apply(template)
        assertEquals(listOf(basic("user:pass")), authorization(template))
    }

    @Test
    fun credentialsWithNonAsciiCharactersAreEncodedAsUtf8() {
        credentials = "usér:pässwörd€"
        val template = RequestTemplate()
        interceptor.apply(template)
        val header = authorization(template)!!.single()
        val decoded = String(Base64.getDecoder().decode(header.removePrefix("Basic ")), Charsets.UTF_8)
        assertEquals("usér:pässwörd€", decoded)
    }
}
