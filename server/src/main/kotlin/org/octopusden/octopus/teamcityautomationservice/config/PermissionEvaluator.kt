package org.octopusden.octopus.teamcityautomationservice.config

import org.octopusden.cloud.commons.security.BasePermissionEvaluator
import org.octopusden.cloud.commons.security.SecurityService
import org.springframework.stereotype.Component

/** Referenced from `@PreAuthorize` as `@permissionEvaluator.hasPermission('<permission>')`. */
@Component("permissionEvaluator")
class PermissionEvaluator(
    securityService: SecurityService,
) : BasePermissionEvaluator(securityService)
