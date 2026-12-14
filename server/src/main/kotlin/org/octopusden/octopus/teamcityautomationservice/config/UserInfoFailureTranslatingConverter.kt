package org.octopusden.octopus.teamcityautomationservice.config

import org.slf4j.LoggerFactory
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpStatus
import org.springframework.security.core.AuthenticationException
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.web.client.RestClientResponseException

/**
 * Wraps the userinfo-based authorities converter so that a failing userinfo call ends as an authentication
 * error (401 through the entry point) instead of an unhandled exception (500).
 *
 * - userinfo answered 401 or 403: the auth server rejected the token, so it is an invalid bearer token;
 * - anything else (5xx, I/O error, timeout): the token could not be checked. This is deliberately not an
 *   AuthenticationServiceException: the resource server's failure handler rethrows that one, which would be a 500.
 *
 * Authentication exceptions pass through unchanged. The token is never logged.
 */
class UserInfoFailureTranslatingConverter(
    private val delegate: Converter<Jwt, Collection<GrantedAuthority>>,
) : Converter<Jwt, Collection<GrantedAuthority>> {
    @Suppress("TooGenericExceptionCaught") // the delegate's RestTemplate can fail in many ways; all are translated
    override fun convert(jwt: Jwt): Collection<GrantedAuthority>? =
        try {
            delegate.convert(jwt)
        } catch (e: AuthenticationException) {
            throw e
        } catch (e: RestClientResponseException) {
            if (e.statusCode == HttpStatus.UNAUTHORIZED || e.statusCode == HttpStatus.FORBIDDEN) {
                log.warn("The auth server's userinfo endpoint rejected the token with {}", e.statusCode.value())
                throw InvalidBearerTokenException("The token was rejected by the auth server's userinfo endpoint", e)
            }
            throw userInfoFailed(e)
        } catch (e: Exception) {
            throw userInfoFailed(e)
        }

    private fun userInfoFailed(e: Exception): OAuth2AuthenticationException {
        log.warn("The auth server's userinfo endpoint failed: {}", e.javaClass.simpleName)
        val message = "The token could not be checked: the auth server's userinfo endpoint failed"
        return OAuth2AuthenticationException(OAuth2Error(USERINFO_UNAVAILABLE, message, null), message, e)
    }

    private companion object {
        const val USERINFO_UNAVAILABLE = "userinfo_unavailable"
        val log = LoggerFactory.getLogger(UserInfoFailureTranslatingConverter::class.java)
    }
}
