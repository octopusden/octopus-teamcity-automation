package org.octopusden.octopus.teamcityautomationservice.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpStatus
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import java.io.IOException
import java.time.Instant

class UserInfoFailureTranslatingConverterTest {
    private val jwt = Jwt("token", Instant.now(), Instant.now().plusSeconds(60), mapOf("alg" to "none"), mapOf("sub" to "caller"))

    private fun converter(delegate: (Jwt) -> Collection<GrantedAuthority>) = UserInfoFailureTranslatingConverter(Converter { delegate(it) })

    @Test
    fun passesTheAuthoritiesThrough() {
        val authorities = listOf(SimpleGrantedAuthority("ROLE_X"))

        assertEquals(authorities, converter { authorities }.convert(jwt))
    }

    @Test
    fun userInfoAnswering401IsAnInvalidToken() {
        assertThrows<InvalidBearerTokenException> {
            converter { throw HttpClientErrorException(HttpStatus.UNAUTHORIZED) }.convert(jwt)
        }
    }

    @Test
    fun userInfoAnswering403IsAnInvalidToken() {
        assertThrows<InvalidBearerTokenException> {
            converter { throw HttpClientErrorException(HttpStatus.FORBIDDEN) }.convert(jwt)
        }
    }

    @Test
    fun userInfoAnswering500IsAUserInfoUnavailableError() {
        val thrown =
            assertThrows<OAuth2AuthenticationException> {
                converter { throw HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR) }.convert(jwt)
            }
        assertEquals("userinfo_unavailable", thrown.error.errorCode)
    }

    @Test
    fun userInfoAnswering404IsAUserInfoUnavailableError() {
        val thrown =
            assertThrows<OAuth2AuthenticationException> {
                converter { throw HttpClientErrorException(HttpStatus.NOT_FOUND) }.convert(jwt)
            }
        assertEquals("userinfo_unavailable", thrown.error.errorCode)
    }

    @Test
    fun anIoFailureIsAUserInfoUnavailableError() {
        val thrown =
            assertThrows<OAuth2AuthenticationException> {
                converter { throw ResourceAccessException("timeout", IOException("Read timed out")) }.convert(jwt)
            }
        assertEquals("userinfo_unavailable", thrown.error.errorCode)
    }

    @Test
    fun anAuthenticationExceptionPassesThroughUnchanged() {
        val failure = InvalidBearerTokenException("already an authentication error")

        val thrown = assertThrows<InvalidBearerTokenException> { converter { throw failure }.convert(jwt) }

        assertSame(failure, thrown)
    }
}
