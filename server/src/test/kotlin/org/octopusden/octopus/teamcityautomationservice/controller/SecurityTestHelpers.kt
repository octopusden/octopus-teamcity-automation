package org.octopusden.octopus.teamcityautomationservice.controller

import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.request.RequestPostProcessor

// JWT post-processors for MockMvc tests. Each helper creates a pre-built JwtAuthenticationToken that bypasses
// the UserInfoGrantedAuthoritiesConverter, so /userinfo does not need to be mocked when @MockBean AuthServerClient
// is in place.

/** An authenticated caller whose role carries CREATE_BUILD_CHAINS. */
fun provisionerJwt(): RequestPostProcessor =
    jwt()
        .jwt { it.claim("preferred_username", "provisioner") }
        .authorities(SimpleGrantedAuthority("ROLE_TEAMCITY_AUTOMATION_PROVISIONER"))

/** An authenticated caller whose role carries no permission. */
fun unprivilegedJwt(): RequestPostProcessor =
    jwt()
        .jwt { it.claim("preferred_username", "intruder") }
        .authorities(SimpleGrantedAuthority("ROLE_UNPRIVILEGED"))
