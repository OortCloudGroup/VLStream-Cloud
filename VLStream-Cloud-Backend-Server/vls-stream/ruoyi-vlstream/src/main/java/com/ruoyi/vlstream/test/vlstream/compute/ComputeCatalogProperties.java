package com.ruoyi.vlstream.test.vlstream.compute;

import com.ruoyi.vlstream.test.vlstream.config.ModelHubProperties;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@RequiredArgsConstructor
@Component
@ConfigurationProperties(prefix = "vlstream.compute.catalog")
public class ComputeCatalogProperties {
    private final ModelHubProperties deployment;
    private String executionAppId;
    private String executionSecret;

    boolean separateIdentity() {
        return executionAppId != null && !executionAppId.isEmpty()
            || executionSecret != null && !executionSecret.isEmpty();
    }

    String callerAppId() {
        if (!separateIdentity()) return deployment.getAppId();
        if (executionAppId == null || executionAppId.trim().isEmpty() || executionAppId.equals(deployment.getAppId())
            || executionSecret == null || executionSecret.trim().length() < 32 || executionSecret.equals(deployment.getSecretKey()))
            throw new IllegalStateException("Invalid compute execution identity");
        return executionAppId;
    }
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private volatile String assignedEnvironmentId;
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private volatile boolean leaseCoordination;
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private volatile boolean standaloneFallback;
    private long refreshMillis = 15000;
    private long maximumAgeMillis = 60000;
    private String snapshotFile = "./data/security/compute-catalog.snapshot";

    public String getEnvironmentId() { return assignedEnvironmentId; }

    void assignEnvironment(String environmentId) {
        assignedEnvironmentId = environmentId;
        if (environmentId != null) standaloneFallback = false;
    }

    boolean isStandaloneFallback() { return standaloneFallback; }

    void markStandaloneFallback() { standaloneFallback = true; }

    boolean usesDeploymentLeases() { return leaseCoordination; }

    void enableDeploymentLeases() { leaseCoordination = true; }

    public boolean configured() {
        String baseUrl = deployment.getBaseUrl();
        return baseUrl != null && !baseUrl.trim().isEmpty();
    }
}
