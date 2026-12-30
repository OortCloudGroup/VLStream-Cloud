package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.ruoyi.common.exception.ServiceException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.FileSystemUtils;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Each reader owns a private directory. Only bounded frames or an encoded clip leave this process. */
public final class VisionWindow implements AutoCloseable {
    private final Path root;
    private Process child;
    private Path active;
    private boolean live;

    public VisionWindow() throws IOException {
        root = Files.createTempDirectory("vls-vision-");
        active = root;
    }

    private void start(JsonNode config) throws IOException {
        for (String file : Arrays.asList("vision_window.py", "camera_rtc_receiver.py", "camera_rtc_tls.py")) {
            try (InputStream in = new ClassPathResource("cloudai/" + file).getInputStream()) {
                Files.copy(in, root.resolve(file));
            }
        }
        ProcessBuilder builder = new ProcessBuilder(interpreter(System.getenv()), "-B", "vision_window.py")
            .directory(root.toFile());
        // Camera addresses and native decoder errors must never appear in logs or command lines.
        builder.redirectErrorStream(true);
        builder.redirectOutput(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null"));
        child = builder.start();
        OutputStream input = child.getOutputStream();
        input.write((config.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        input.flush();
        if (!config.has("source")) input.close();
    }

    static String interpreter(Map<String,String> env) {
        for (String key : Arrays.asList("VLS_VISION_PYTHON", "PLATFORM_RECORDING_PYTHON")) {
            String path = env.get(key);
            if (path != null && !path.trim().isEmpty()) return path.trim();
        }
        return File.separatorChar == '\\' ? "python" : "python3";
    }

    public void live(JsonNode source, int maxIntervalMs) throws IOException {
        live = true;
        start(JsonNodeFactory.instance.objectNode().put("maxIntervalMs", maxIntervalMs).set("source", source));
    }

    public byte[] sample(List<byte[]> frames) throws Exception {
        for (int i = 0; i < frames.size(); i++) Files.write(root.resolve(i + ".jpg"), frames.get(i));
        start(JsonNodeFactory.instance.objectNode().put("sample", true));
        if (!child.waitFor(15, TimeUnit.SECONDS) || child.exitValue() != 0) throw new IOException("Sample failed");
        return clip();
    }

    public void recorded(InputStream input, double center) throws Exception {
        try (OutputStream out = Files.newOutputStream(root.resolve("source.mp4"))) {
            byte[] buffer = new byte[65536];
            long total = 0;
            for (int n; (n = input.read(buffer)) != -1;) {
                if ((total += n) > 256L * 1024 * 1024) throw new IOException("Oversized video");
                out.write(buffer, 0, n);
            }
        }
        start(JsonNodeFactory.instance.objectNode().put("center", center));
        if (!child.waitFor(40, TimeUnit.SECONDS) || child.exitValue() != 0 || !ready())
            throw new ServiceException("告警录像不可解码或时序证据不足");
    }

    public boolean ready() throws IOException {
        if (live && active.equals(root)) {
            Path pending = root.resolve("segments");
            if (!Files.isDirectory(pending)) return false;
            try (java.util.stream.Stream<Path> segments = Files.list(pending)) {
                active = segments.filter(p -> p.getFileName().toString().matches("[0-9]{12}"))
                    .min(Comparator.naturalOrder()).orElse(root);
            }
        }
        return Files.isRegularFile(active.resolve("ready"));
    }
    public long missed() throws IOException {
        Path marker = root.resolve("missed");
        return Files.exists(marker) ? Long.parseLong(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)) : 0;
    }
    public boolean alive() { return child != null && child.isAlive(); }
    /** Only fixed codes cross the process boundary. Native errors may contain camera credentials. */
    public String exitReason() {
        return exitReason(child.exitValue());
    }
    static String exitReason(int code) {
        switch (code) {
            case 41: return "服务端视频处理依赖缺失或版本不兼容";
            case 42: return "无法打开视频流，请检查摄像机连接和取流授权";
            case 43: return "视频流中断或无法解码，请检查视频源和编码格式";
            case 44: return "服务端无法生成视频片段，请检查编码器和临时存储";
            case 45: return "CameraRTC 连接中断，请检查信令和媒体网络";
            default: return "服务端视频进程异常退出（" + code + "），请检查视频处理环境";
        }
    }
    public long capturedAt() throws IOException {
        return Long.parseLong(new String(Files.readAllBytes(active.resolve("ready")), StandardCharsets.US_ASCII));
    }
    public void consumed(int nextIntervalMs) throws IOException {
        if (!live || active.equals(root)) throw new IOException("No live segment");
        FileSystemUtils.deleteRecursively(active);
        active = root;
        // One acknowledgement for each completed segment. Capture continues throughout inference.
        OutputStream control = child.getOutputStream();
        control.write((nextIntervalMs + "\n").getBytes(StandardCharsets.US_ASCII));
        control.flush();
    }
    public Path clipPath() { return active.resolve("window.mp4"); }
    public Path imagePath() { return active.resolve("3.jpg"); }

    private byte[] bytes(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 8388608)
            throw new IOException("Invalid evidence");
        return Files.readAllBytes(path);
    }

    public byte[] clip() throws IOException { return bytes(clipPath()); }
    public List<byte[]> frames() throws IOException {
        List<byte[]> images = new ArrayList<>();
        for (int i = 0; i < (live ? 4 : 6); i++) images.add(bytes(active.resolve(i + ".jpg")));
        return images;
    }

    @Override public void close() throws IOException {
        boolean interrupted = Thread.interrupted();
        try {
            if (live && child != null) {
                // A Windows venv launcher may have a separate interpreter process.
                // End capture through the control pipe before stopping the launcher.
                try { child.getOutputStream().close(); } catch (IOException alreadyClosed) { /* process exited */ }
                try { child.waitFor(2, TimeUnit.SECONDS); }
                catch (InterruptedException stop) { interrupted = true; }
            }
            if (alive()) {
                child.destroyForcibly();
                try { child.waitFor(5, TimeUnit.SECONDS); }
                catch (InterruptedException stop) { interrupted = true; }
            }
            for (int retry = 0; ; retry++) {
                try {
                    FileSystemUtils.deleteRecursively(root);
                    break;
                } catch (FileSystemException busy) {
                    if (retry >= 4 || File.separatorChar != '\\') throw busy;
                    try { Thread.sleep(50L << retry); }
                    catch (InterruptedException stop) { interrupted = true; }
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
