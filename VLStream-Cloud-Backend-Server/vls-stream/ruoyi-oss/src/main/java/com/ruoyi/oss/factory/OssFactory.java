/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.oss.factory;

import com.ruoyi.common.constant.CacheNames;
import com.ruoyi.common.utils.JsonUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.common.utils.redis.CacheUtils;
import com.ruoyi.common.utils.redis.RedisUtils;
import com.ruoyi.oss.constant.OssConstant;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.oss.exception.OssException;
import com.ruoyi.oss.properties.OssProperties;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import cn.hutool.crypto.SecureUtil;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Factory
 *
 * @author Lion Li
 */
@Slf4j
public class OssFactory {

    private static final Map<String, OssClient> CLIENT_CACHE = new ConcurrentHashMap<>();

    /**
     * Get instance
     */
    public static OssClient instance() {
        return instance(defaultConfigKey());
    }

    private static String defaultConfigKey() {
        String overrideKey = System.getenv("VLSTREAM_DEFAULT_OSS_CONFIG_KEY");
        if (StringUtils.isNotBlank(overrideKey)) {
            return overrideKey.trim();
        }
        String configKey = RedisUtils.getCacheObject(OssConstant.DEFAULT_CONFIG_KEY);
        if (StringUtils.isEmpty(configKey)) {
            throw new OssException("文件存储服务类型无法找到!");
        }
        return configKey;
    }

    /**
     * Get instance
     */
    public static OssClient instance(String configKey) {
        return client(configKey, properties(configKey));
    }

    private static OssProperties properties(String configKey) {
        String json = CacheUtils.get(CacheNames.SYS_OSS_CONFIG, configKey);
        if (json == null) {
            throw new OssException("系统异常, '" + configKey + "'配置信息不存在!");
        }
        return JsonUtils.parseObject(json, OssProperties.class);
    }

    public static StorageTarget defaultTarget() {
        String key = defaultConfigKey();
        OssProperties p = properties(key);
        if (StringUtils.isBlank(p.getEndpoint())) throw new OssException("归档存储端点未配置");
        return new StorageTarget(key, p.getBucketName(), SecureUtil.sha256(p.storageIdentity()));
    }

    public static OssClient instanceFor(StorageTarget target) {
        OssProperties p = properties(target.configKey);
        // Initializing an OSS client can create a bucket. Validate its location first.
        target.require(p.getBucketName(), p.storageIdentity());
        return client(target.configKey, p);
    }

    @Getter
    public static final class StorageTarget {
        private final String configKey;
        private final String bucket;
        private final String identityHash;

        @JsonCreator
        public StorageTarget(@JsonProperty("configKey") String configKey, @JsonProperty("bucket") String bucket,
                             @JsonProperty("identityHash") String identityHash) {
            if (StringUtils.isBlank(configKey) || StringUtils.isBlank(bucket)
                    || identityHash == null || !identityHash.matches("[a-f0-9]{64}"))
                throw new OssException("归档存储目标信息不完整");
            this.configKey = configKey;
            this.bucket = bucket;
            this.identityHash = identityHash;
        }

        public void require(String actualBucket, String actualIdentity) {
            if (!bucket.equals(actualBucket) || actualIdentity == null || !identityHash.equals(SecureUtil.sha256(actualIdentity)))
                throw new OssException("归档存储位置已变化，请恢复任务提交时的配置");
        }
    }

    private static OssClient client(String configKey, OssProperties properties) {
        OssClient client = CLIENT_CACHE.get(configKey);
        if (client == null) {
            client = new OssClient(configKey, properties);
            CLIENT_CACHE.put(configKey, client);
            log.info("创建OSS实例 key => {}", configKey);
            return client;
        }
        // configuration new Build
        if (!client.checkPropertiesSame(properties)) {
            client = new OssClient(configKey, properties);
            CLIENT_CACHE.put(configKey, client);
            log.info("重载OSS实例 key => {}", configKey);
            return client;
        }
        return client;
    }

}
