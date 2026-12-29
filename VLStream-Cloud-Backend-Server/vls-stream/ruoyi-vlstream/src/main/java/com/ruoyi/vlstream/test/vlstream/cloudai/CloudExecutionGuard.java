package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeCatalogProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A standalone scope can have the same name as a platform assignment in a shared database. */
@Component
@RequiredArgsConstructor
final class CloudExecutionGuard {
    private final ComputeCatalogProperties catalog;

    private boolean assigned(String scope) {
        String environment = catalog.getEnvironmentId();
        return environment != null && scope.startsWith(environment + ":");
    }

    // Only catalog-managed resources freeze an execution revision. Legacy and private jobs
    // have none. Filter before LIMIT and when claiming, so foreign jobs never take a slot.
    String runFilter(String scope) {
        return assigned(scope) ? "" : " AND JSON_EXTRACT(snapshot_json,'$.resource.executionRevision') IS NULL";
    }

    String groupFilter(String scope) {
        return assigned(scope) ? "" : " AND JSON_EXTRACT(resource_json,'$.resource.executionRevision') IS NULL";
    }

    String scheduleFilter(String scope) {
        return assigned(scope) ? "" : " AND NOT EXISTS (SELECT 1 FROM vls_cloud_ai_scene s"
            + " WHERE s.id=vls_cloud_ai_task.scene_id AND s.tenant_id=vls_cloud_ai_task.tenant_id"
            + " AND s.actor_id=vls_cloud_ai_task.actor_id"
            + " AND JSON_EXTRACT(s.config_json,'$.resource.executionRevision') IS NOT NULL)";
    }

    /** Recheck the locked snapshot before changing state, including cancellation and skipped windows. */
    boolean allows(String scope, JsonNode snapshot) {
        JsonNode resource = snapshot.path("resource");
        if (!resource.has("executionRevision")) return true;
        String environment = catalog.getEnvironmentId();
        return environment != null && scope.startsWith(environment + ":")
            && environment.equals(resource.path("executionEnvironment").asText(environment));
    }
}
