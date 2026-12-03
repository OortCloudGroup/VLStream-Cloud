package com.ruoyi.vlstream.test.vlstream.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;

import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("dev")
@EnabledIfEnvironmentVariable(named = "VLS_MEMORY_TEST_REDIS", matches = ".+")
class VlsAssistantMemoryRedisTest {
    @Test
    void simultaneousGuideAndBrowserReceiptsAppendOneQuestionAndNeverReplaceIt() {
        Config config = new Config();
        SingleServerConfig server = config.useSingleServer().setAddress(System.getenv("VLS_MEMORY_TEST_REDIS"))
            .setConnectionMinimumIdleSize(1).setConnectionPoolSize(4);
        String password = System.getenv("VLS_MEMORY_TEST_PASSWORD");
        if (password != null && !password.isEmpty()) server.setPassword(password);
        String database = System.getenv("VLS_MEMORY_TEST_DATABASE");
        if (database != null) server.setDatabase(Integer.parseInt(database));
        RedissonClient redis = Redisson.create(config);
        String key = "vls:qa:guide-dedup:" + UUID.randomUUID();
        try {
            String request = UUID.randomUUID().toString();
            String row = "{\"origin\":\"USER_QUESTION\",\"question\":\"查看标注候选\",\"requestId\":\"" + request + "\"}";
            CompletableFuture<Long> first = CompletableFuture.supplyAsync(() -> append(redis, key, request, row));
            assertEquals(1L, append(redis, key, request, row));
            assertEquals(1L, first.join().longValue());
            assertEquals(0L, append(redis, key, request, row.replace("查看标注候选", "查看设备")));
            assertEquals(Collections.singletonList(row), redis.getList(key, StringCodec.INSTANCE).readAll());
        } finally {
            try { redis.getKeys().delete(key); } finally { redis.shutdown(); }
        }
    }

    private long append(RedissonClient redis, String key, String request, String row) {
        return redis.getScript(StringCodec.INSTANCE).<Long>eval(RScript.Mode.READ_WRITE, VlsAssistantMemory.APPEND_TURN,
            RScript.ReturnType.INTEGER, Collections.singletonList(key), "-", row, "64", "60", "1", request);
    }
}
