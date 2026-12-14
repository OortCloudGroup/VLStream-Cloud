package com.ruoyi.oss.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("dev")
class OssClientTest {

    @Test
    void resolvesOnlyTheConfiguredEndpointAlias() {
        String alias = "old-store:9000=local-store:9000";
        assertEquals("local-store:9000", OssClient.resolveEndpointAlias("old-store:9000", alias));
        assertEquals("http://local-store:9000", OssClient.resolveEndpointAlias("http://old-store:9000", alias));
        assertEquals("other-store:9000", OssClient.resolveEndpointAlias("other-store:9000", alias));
        assertEquals("old-store:9000", OssClient.resolveEndpointAlias("old-store:9000", null));
    }

    @Test
    void usesAwsDefaultRegionWhenConfigurationIsBlank() {
        assertEquals("us-east-1", OssClient.resolveRegion(null));
        assertEquals("us-east-1", OssClient.resolveRegion(""));
        assertEquals("us-east-1", OssClient.resolveRegion("  "));
    }

    @Test
    void preservesConfiguredRegionAfterTrimmingWhitespace() {
        assertEquals("cn-north-1", OssClient.resolveRegion(" cn-north-1 "));
    }
}
