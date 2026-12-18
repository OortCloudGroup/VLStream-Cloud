package com.ruoyi.vlstream.test.vlstream.compute;

import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** The execution catalog supplies the environment. A local property is only for legacy supply or standalone fallback. */
@Data
@Component
@ConfigurationProperties(prefix = "vlstream.compute.shared-pool")
public class ComputeSharedQueueProperties {
    public static final String DEFAULT_STANDALONE_ENVIRONMENT_ID = "local";
    private String environmentId;
    @Autowired
    private ComputeCatalogProperties catalog;

    public String getEnvironmentId() {
        if (catalog == null || !catalog.configured()) return environmentId;
        if (catalog.getEnvironmentId() != null) return catalog.getEnvironmentId();
        if (catalog.isStandaloneFallback()) return localEnvironmentId();
        return null;
    }

    private String localEnvironmentId() {
        return environmentId != null && !environmentId.trim().isEmpty()
            ? environmentId.trim()
            : DEFAULT_STANDALONE_ENVIRONMENT_ID;
    }
}
