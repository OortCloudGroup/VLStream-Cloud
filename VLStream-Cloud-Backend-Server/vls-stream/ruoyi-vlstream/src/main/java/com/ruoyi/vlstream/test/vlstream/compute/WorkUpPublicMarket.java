package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Presentation only. Never registered as a ComputeNode or used for selection. */
@Component
@RequiredArgsConstructor
public class WorkUpPublicMarket {
    private static final String ORIGIN = "https://workup.oortcloudsmart.com:2443/bus/";
    private final ComputeCatalogProperties catalog;
    private final ConfiguredComputeRegistry registry;
    private final ObjectMapper json;
    private long retryAt;
    private List<ComputeMarketService.Resource> cached = Collections.emptyList();

    synchronized List<ComputeMarketService.Resource> offers() {
        String base = catalog.getDeployment().getBaseUrl();
        if (!(ORIGIN + "apaas-deployment-service").equals(base) || catalog.getEnvironmentId() != null
            || !registry.allIds().isEmpty()) return Collections.emptyList();
        long now = System.currentTimeMillis();
        if (now < retryAt) return cached;
        retryAt = now + 10000;
        try {
            List<ComputeMarketService.Resource> items = new ArrayList<>();
            for (int page = 1; page <= 100; page++) {
                JsonNode data = fetch(page);
                if (!data.path("items").isArray() || data.path("items").size() > 20
                    || data.path("page").asInt() != page || !data.path("total").isIntegralNumber())
                    throw new IllegalArgumentException("Invalid public market");
                for (JsonNode item : data.path("items")) items.add(project(item, items.size()));
                if (data.path("total").asInt() <= items.size() || data.path("items").size() < 20) break;
            }
            cached = Collections.unmodifiableList(items);
        } catch (Exception unavailable) {
            cached = Collections.emptyList();
        }
        return cached;
    }

    JsonNode fetch(int page) throws Exception {
        URL url = new URL(ORIGIN + "apaas-vls-server/vlsCompute/public-market?page=" + page + "&pageSize=20");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(5000);
            if (connection.getResponseCode() != 200) throw new java.io.IOException("Public market unavailable");
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (bytes.size() + count > 262144) throw new java.io.IOException("Public market too large");
                    bytes.write(buffer, 0, count);
                }
                return json.readTree(bytes.toByteArray());
            }
        } finally { connection.disconnect(); }
    }

    ComputeMarketService.Resource project(JsonNode item, int index) {
        String billing = item.path("billingType").asText();
        if (!item.path("name").isTextual() || !("FREE".equals(billing) || "POINTS".equals(billing)))
            throw new IllegalArgumentException("Invalid offer");
        ComputeMarketService.Resource row = new ComputeMarketService.Resource();
        row.setId("public-" + index);
        row.setName(item.path("name").asText());
        row.setGpuModel(item.path("gpuModel").asText(""));
        row.setBillingType(billing);
        row.setSchedulingMode(item.path("schedulingMode").asText(""));
        if (item.path("specifications").isObject()) {
            Map<String,Object> spec = json.convertValue(item.get("specifications"),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>() {});
            row.setSpecifications(ConfiguredComputeRegistry.specifications(spec, true));
        }
        row.setUserHourlyPrice(item.path("userHourlyPrice").asText(null));
        row.setPriceCurrency(item.path("priceCurrency").asText(null));
        row.setPriceUnit(item.path("priceUnit").asText(null));
        row.setPricePolicy(item.path("pricePolicy").asText(null));
        // Display evidence only. Never turn a platform state into local admission.
        String state = item.path("executionOccupancy").asText();
        row.setWorkUpStatusProvided(item.has("executionOccupancy"));
        row.setExecutionOccupancy("FREE".equals(state) || "OCCUPIED".equals(state) ? state : "UNKNOWN");
        row.setHealthState("UNKNOWN");
        row.setClaimState("PENDING_CONFIGURATION");
        row.setMessage("公开规格，仅供查看，当前环境未获得执行授权");
        return row;
    }
}
