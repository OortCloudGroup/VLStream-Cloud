package com.ruoyi.vlstream.test.vlstream.compute;

import com.ruoyi.common.exception.ServiceException;
import java.util.List;
import java.math.BigDecimal;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Publication is attached to a real company-managed node; it never grants execution eligibility. */
@Service
@RequiredArgsConstructor
public class CompanyComputeOfferService {
    private final JdbcTemplate jdbc;
    private final CompanyComputeOfferAuthority authority;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ConfiguredComputeRegistry configured;
    private static final String LINKED = " FROM vls_company_compute_offer c JOIN vls_compute_node n ON n.id=c.node_id"
        + " AND n.provider=c.provider AND n.provider_instance_id=c.provider_instance_id";
    private static final String PUBLISHED = LINKED + " WHERE c.published=1 AND n.resource_scope='PLATFORM'";
    public static final String PENDING = "待配置SSH身份；收费待开通。";
    private static final BigDecimal OFFICIAL_DISPLAY_PRICE = new BigDecimal("13.00");

    @Data
    public static class Record {
        private String offerCode;
        private String displayName;
        private String gpuModel;
        private String provider;
        private String providerProduct;
        private String providerInstanceId;
        @com.fasterxml.jackson.databind.annotation.JsonSerialize(using=com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
        private Long nodeId;
        private boolean published;
    }

    public List<Record> managementList() {
        authority.requirePublisherForTenant(authority.tenant());
        return jdbc.query("SELECT c.offer_code,n.name AS display_name,n.gpu_model,n.provider,n.provider_product,n.provider_instance_id,c.node_id,c.published"
            + LINKED + " WHERE n.tenant_id=? ORDER BY c.offer_code", new BeanPropertyRowMapper<>(Record.class), authority.tenant());
    }

    @Transactional(rollbackFor=Exception.class)
    public void publish(String code, boolean published) {
        List<ComputeNode> nodes = jdbc.query("SELECT n.*" + LINKED + " WHERE c.offer_code=? FOR UPDATE", new BeanPropertyRowMapper<>(ComputeNode.class), code);
        if (nodes.isEmpty()) throw new ServiceException("公司供给不存在或尚未关联管理记录", 404);
        ComputeNode node=nodes.get(0);
        String actor=authority.requirePublisherForTenant(node.getTenantId());
        // This operation changes visibility only, never credentials, enabled, readiness, price or billing policy.
        jdbc.update("UPDATE vls_company_compute_offer SET published=?,updated_by=?,updated_at=CURRENT_TIMESTAMP WHERE offer_code=?",
            published?1:0,actor,code);
        jdbc.update("UPDATE vls_compute_node SET resource_scope=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",
            published?"PLATFORM":"COMPANY",node.getId(),node.getTenantId());
    }

    public boolean linked(Long id) {
        if(id==null)return false;
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM vls_company_compute_offer WHERE node_id=?",Integer.class,id);
        return count!=null && count>0;
    }

    public String code(Long id) {
        List<String> codes=jdbc.queryForList("SELECT offer_code FROM vls_company_compute_offer WHERE node_id=?",String.class,id);
        return codes.isEmpty()?null:codes.get(0);
    }

    public boolean canPublish(ComputeNode node) {
        try { authority.requirePublisherForTenant(node.getTenantId());return true; }
        catch(ServiceException denied) { return false; }
    }

    public List<ComputeNode> publisherManagementNodes() {
        try { authority.requirePublisherForTenant(authority.tenant()); }
        catch(ServiceException denied) { return java.util.Collections.emptyList(); }
        List<ComputeNode> nodes=jdbc.query("SELECT n.*"+LINKED+" WHERE n.tenant_id=?",new BeanPropertyRowMapper<>(ComputeNode.class),authority.tenant());
        // Preserve exact persisted tenant equality even on a case-insensitive database collation.
        nodes.removeIf(node -> !canPublish(node));
        return nodes;
    }

    public void requireNodePublisher(Long id) {
        List<String> tenants=jdbc.queryForList("SELECT n.tenant_id"+LINKED+" WHERE n.id=?",String.class,id);
        if(tenants.isEmpty())throw new ServiceException("公司供给不存在",404);
        authority.requirePublisherForTenant(tenants.get(0));
    }

    @Transactional(rollbackFor=Exception.class)
    public void publishNode(Long id,ComputeRequests.Offer request) {
        if(!"POINTS".equals(request.getBillingType()) || request.getPointsPerHour()!=null
            || !"INSTANCE_EXCLUSIVE".equals(request.getSchedulingMode()))
            throw new ServiceException("此公司实例仅管理收费待开通展示，不能修改计费或执行资格",403);
        publish(code(id),request.isPublished());
    }

    public long publishedCount() {
        List<Object> parameters = new java.util.ArrayList<>();
        String filter = publishedFilter(parameters);
        Long count = parameters.isEmpty() ? jdbc.queryForObject("SELECT COUNT(*)" + filter, Long.class)
            : jdbc.queryForObject("SELECT COUNT(*)" + filter, Long.class, parameters.toArray());
        return count==null?0:count;
    }

    /** An explicit central alias and its verified provider identity supersede this historical display row. */
    private String publishedFilter(List<Object> parameters) {
        StringBuilder filter = new StringBuilder(PUBLISHED);
        if (configured != null) configured.centralizedCompanyOfferBindings().forEach((id, instances) -> {
            for (String instance : instances) {
                filter.append(" AND NOT (n.id=? AND n.provider='autodl' AND n.provider_instance_id=?)");
                parameters.add(id); parameters.add(instance);
            }
        });
        return filter.toString();
    }

    /** Same publication and replacement rules as the market, without management or billing details. */
    java.util.Map<Long, String> publishedNames() {
        List<Object> parameters = new java.util.ArrayList<>();
        String sql = "SELECT n.id,n.name" + publishedFilter(parameters);
        java.util.Map<Long, String> names = new java.util.LinkedHashMap<>();
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs ->
            names.put(rs.getLong("id"), displayText(rs.getString("name"), "OortCloud GPU")), parameters.toArray());
        return names;
    }

    public List<ComputeMarketService.Resource> marketResources(int limit,int offset) {
        if(limit<1 || limit>200 || offset<0)throw new IllegalArgumentException("Invalid company pagination");
        List<Object> parameters = new java.util.ArrayList<>();
        String filter = publishedFilter(parameters); parameters.add(limit); parameters.add(offset);
        return jdbc.query("SELECT n.*"+filter+" ORDER BY c.offer_code LIMIT ? OFFSET ?",(rs,index)->{
            ComputeNode node=new BeanPropertyRowMapper<>(ComputeNode.class).mapRow(rs,index);
            ComputeMarketService.Resource resource=new ComputeMarketService.Resource();
            resource.setId(String.valueOf(node.getId()));
            resource.setName(displayText(node.getName(),"OortCloud GPU"));
            resource.setGpuModel(displayText(node.getGpuModel(),"GPU"));
            resource.setProvider(node.getProvider());resource.setScope("PLATFORM");
            resource.setBillingType("POINTS");resource.setSchedulingMode("INSTANCE_EXCLUSIVE");
            if (hasOfficialDisplayPrice(node)) {
                resource.setUserHourlyPrice(OFFICIAL_DISPLAY_PRICE.toPlainString());
                resource.setPriceCurrency("CNY");
                resource.setPriceUnit("PER_INSTANCE_HOUR");
                resource.setPricePolicy("VLS_FIXED");
            }
            resource.setClaimState("PENDING_CONFIGURATION");
            resource.setPowerState("UNKNOWN");resource.setCapacityState("UNKNOWN");resource.setHealthState("UNTESTED");
            resource.setCanManage(canPublish(node));
            resource.setMessage(PENDING);
            return resource;
        },parameters.toArray());
    }

    /** Anonymous display contract; internal instance identity never leaves this mapper. */
    public List<ComputePublicMarketService.Offer> publicMarketOffers(int limit, int offset) {
        if (limit < 1 || limit > 20 || offset < 0) throw new IllegalArgumentException("Invalid public pagination");
        List<Object> parameters = new java.util.ArrayList<>();
        String filter = publishedFilter(parameters); parameters.add(limit); parameters.add(offset);
        return jdbc.query("SELECT n.id,n.name,n.gpu_model,n.billing_type,n.points_per_hour,"
            + "n.provider,n.provider_product,n.provider_instance_id" + filter + " ORDER BY c.offer_code LIMIT ? OFFSET ?", (rs, index) -> {
                ComputeNode node = new BeanPropertyRowMapper<>(ComputeNode.class).mapRow(rs, index);
                ComputePublicMarketService.Offer offer = new ComputePublicMarketService.Offer();
                offer.setName(displayText(node.getName(), "GPU resource"));
                offer.setGpuModel(displayText(node.getGpuModel(), "GPU"));
                offer.setBillingType("POINTS");
                BigDecimal price = node.getPointsPerHour();
                if (hasOfficialDisplayPrice(node)) {
                    ComputePublicMarketService.projectFixedPrice(offer, OFFICIAL_DISPLAY_PRICE, "CNY");
                } else if ("POINTS".equals(node.getBillingType()) && price != null && price.signum() >= 0) {
                    offer.setPrice(price);
                    offer.setPriceUnit("POINTS_PER_HOUR");
                }
                offer.setSchedulingMode("INSTANCE_EXCLUSIVE");
                offer.setPowerState("UNKNOWN");
                offer.setHealthState("UNKNOWN");
                offer.setAvailability("PAID_DISABLED");
                return offer;
            }, parameters.toArray());
    }

    /** Advertised price of the original display-only company offer. Quotes use the execution catalog. */
    private static boolean hasOfficialDisplayPrice(ComputeNode node) {
        return Long.valueOf(792022144331380001L).equals(node.getId()) && "autodl".equals(node.getProvider())
            && "AUTODL_PRO".equals(node.getProviderProduct()) && "pro-7920a22db144".equals(node.getProviderInstanceId())
            && "POINTS".equals(node.getBillingType());
    }

    static String displayText(String value,String fallback) {
        if(value==null || value.trim().isEmpty() || value.length()>100
            || value.matches("(?is).*(?:[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}|[:/@=\\\\]|password|token|secret|ssh|credential|[a-z0-9-]+\\.(?:com|net|org|cn|local|internal)\\b).*"))return fallback;
        return value.replaceAll("[\\p{Cntrl}]","").trim();
    }
}
