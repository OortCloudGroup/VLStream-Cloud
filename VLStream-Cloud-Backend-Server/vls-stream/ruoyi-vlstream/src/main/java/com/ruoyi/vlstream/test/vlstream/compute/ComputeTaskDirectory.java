package com.ruoyi.vlstream.test.vlstream.compute;

import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only directory for task grouping. Seeing a server does not grant execution or management rights. */
@Service
@RequiredArgsConstructor
class ComputeTaskDirectory {
    private final JdbcTemplate jdbc;
    private final ConfiguredComputeRegistry registry;
    private final ComputeNodeOwnershipService ownership;
    private final CompanyComputeOfferService company;
    private final WorkUpPublicMarket workUp;

    List<ComputeMarketService.Resource> publicOffers() {
        return workUp.offers();
    }

    Map<Long, String> local(String tenant, boolean hasPublicOffers) {
        Map<Long, String> names = new LinkedHashMap<>(registry.publishedNames());
        // CompanyComputeMarketProjection replaces linked company rows with either the
        // WorkUp directory or the local published offers. Never include both copies.
        if (!hasPublicOffers) company.publishedNames().forEach(names::putIfAbsent);
        String viewer = ownership.viewer();
        String legacy = ownership.legacyViewer();
        String sql = "SELECT n.id,n.name,n.resource_scope,n.tenant_id,n.management_owner_subject,"
            + "n.gpu_index,n.provider_gpu_amount,n.power_checked_at,n.capacity_state,n.capacity_checked_at,"
            + "n.probe_time,n.probe_json FROM vls_compute_node n"
            + " WHERE (n.provider IS NULL OR n.provider<>'self')"
            + " AND NOT EXISTS (SELECT 1 FROM vls_company_compute_offer c WHERE c.node_id=n.id)"
            + " AND (n.resource_scope='PLATFORM' OR (n.resource_scope='PRIVATE' AND n.enabled=1"
            + " AND n.public_instance_key IS NULL AND n.scheduling_mode='INSTANCE_EXCLUSIVE'"
            + " AND n.tenant_id=? AND n.management_owner_subject IN (?,?)))";
        long now = System.currentTimeMillis();
        for (ComputeNode node : jdbc.query(sql, new BeanPropertyRowMapper<>(ComputeNode.class), tenant, viewer, legacy)) {
            if (!node.getId().equals(registry.canonicalId(node.getId()))) continue;
            if (!"PLATFORM".equals(node.getResourceScope())) {
                // The DB collation can be case insensitive. Admin rights alone do not confer private use.
                String owner = node.getManagementOwnerSubject();
                if (!tenant.equals(node.getTenantId()) || StringUtils.isBlank(owner)
                        || !(owner.equals(viewer) || owner.equals(legacy))
                        || ComputeAvailability.noGpu(node, now) || ComputeAvailability.noCapacity(node, now)) continue;
            }
            names.putIfAbsent(node.getId(), node.getName());
        }
        return names;
    }
}
