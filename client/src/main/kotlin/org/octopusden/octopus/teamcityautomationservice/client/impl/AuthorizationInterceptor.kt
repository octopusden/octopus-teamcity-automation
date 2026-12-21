package org.octopusden.octopus.teamcityautomationservice.client.impl

import feign.RequestInterceptor
import feign.RequestTemplate
import java.util.Base64

/**
 * Sets the `Authorization` header from the current credentials on every attempt: `Bearer <token>` when the token is
 * not blank, else `Basic <base64(user:password)>` when the credentials are not blank, else the request fails with
 * [IllegalArgumentException]. Feign reuses the template on a retry, and `header` appends, so the old value is removed
 * first: a rotated token is sent once, and a switch from the token to the credentials sends only the credentials.
 */
internal class AuthorizationInterceptor(
    private val tokenSupplier: () -> String?,
    private val credentialsSupplier: () -> String?,
) : RequestInterceptor {
    override fun apply(template: RequestTemplate) {
        template.removeHeader(AUTHORIZATION)
        val token = tokenSupplier()
        val credentials = credentialsSupplier()
        when {
            !token.isNullOrBlank() -> template.header(AUTHORIZATION, "Bearer $token")
            // ":" alone is an empty user and an empty password
            !credentials.isNullOrBlank() && credentials.replace(":", "").isNotBlank() ->
                template.header(
                    AUTHORIZATION,
                    "Basic ${Base64.getEncoder().encodeToString(credentials.toByteArray(Charsets.UTF_8))}",
                )
            else -> throw IllegalArgumentException("Bearer token or basic credentials must be provided")
        }
    }

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}
