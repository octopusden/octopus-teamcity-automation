package org.octopusden.octopus.teamcityautomationservice.service.impl

/** The project parameters that say who a chain was created for and whether creation finished. */
internal object BuildChainParameters {
    const val COMPONENT_ID = "octopus.provisioning.componentId"
    const val MINOR_VERSION = "octopus.provisioning.minorVersion"
    const val PARENT_PROJECT_ID = "octopus.provisioning.parentProjectId"
    const val CONFIGURATION = "octopus.provisioning.configuration"
    const val STATE = "octopus.provisioning.state"
    const val STATE_INCOMPLETE = "incomplete"
    const val STATE_COMPLETE = "complete"
}
