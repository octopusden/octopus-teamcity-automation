package org.octopusden.octopus.teamcityautomationservice.config

import org.octopusden.octopus.automation.teamcity.buildchain.BuildChainConfig
import org.springframework.boot.context.properties.ConfigurationProperties

/** How the service shapes the chains it creates. */
@ConfigurationProperties("build-chains")
data class BuildChainsProperties(
    /** The branch spec of the VCS roots of a chain whose request has none. */
    val defaultBranchSpec: String = BuildChainConfig.DEFAULT_BRANCH_SPEC,
    /** TeamCity projects chains may be created under, together with every project below them; empty allows none. */
    val allowedParentProjects: List<String> = emptyList(),
    /** Templates extra stages may use, besides the service's own BuildChainConfig templates; empty allows only those. */
    val allowedTemplates: List<String> = emptyList(),
)
