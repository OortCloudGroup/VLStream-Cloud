package com.ruoyi.vlstream.test.vlstream.audio;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "vlstream.audio-monitor")
public class AudioMonitorProperties {
    private boolean enabled = true;
    private String python = "python";
    private String workDir = System.getProperty("java.io.tmpdir") + "/vls-audio-monitor";
    private int maxConcurrentStreams = 16;
    private int heartbeatIntervalSeconds = 10;
}
