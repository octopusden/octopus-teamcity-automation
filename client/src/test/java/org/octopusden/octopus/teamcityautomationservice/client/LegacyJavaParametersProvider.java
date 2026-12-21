package org.octopusden.octopus.teamcityautomationservice.client;

import org.octopusden.octopus.teamcityautomationservice.client.impl.TeamcityAutomationServiceClientParametersProvider;

/**
 * Implements only the members that existed before basic credentials were added, as a provider compiled
 * against the previous version does. It compiles only if the other members are real JVM default methods.
 */
public class LegacyJavaParametersProvider implements TeamcityAutomationServiceClientParametersProvider {
    private final String apiUrl;

    public LegacyJavaParametersProvider(String apiUrl) {
        this.apiUrl = apiUrl;
    }

    @Override
    public String getApiUrl() {
        return apiUrl;
    }

    @Override
    public int getConnectTimeoutInMillis() {
        return 5_000;
    }

    @Override
    public int getReadTimeoutInMillis() {
        return 5_000;
    }

    @Override
    public String getBearerToken() {
        return "legacy-token";
    }
}
