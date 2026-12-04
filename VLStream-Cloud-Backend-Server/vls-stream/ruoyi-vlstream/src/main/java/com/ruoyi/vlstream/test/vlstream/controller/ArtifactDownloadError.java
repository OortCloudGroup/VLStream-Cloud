package com.ruoyi.vlstream.test.vlstream.controller;

import lombok.extern.slf4j.Slf4j;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Slf4j
final class ArtifactDownloadError {
    private ArtifactDownloadError() {}

    static void write(HttpServletResponse response, int status, String message) {
        if (response.isCommitted()) return;
        try {
            byte[] body = message.getBytes(StandardCharsets.UTF_8);
            response.resetBuffer();
            response.setStatus(status);
            response.setHeader("Content-Disposition", "inline");
            response.setHeader("X-Model-SHA256", "");
            response.setContentType("text/plain;charset=UTF-8");
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
        } catch (IOException | IllegalStateException ex) {
            log.warn("写入下载错误响应失败", ex);
        }
    }
}
