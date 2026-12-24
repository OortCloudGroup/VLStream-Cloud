package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import com.twelvemonkeys.imageio.plugins.jpeg.JPEGImageReader;
import lombok.Data;
import org.springframework.stereotype.Component;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Basic image decoding and ISO BMFF container integrity checks; no GPU or external process required. */
@Component
public class SampleMediaInspector {
    public static final int MAX_FILE_BYTES = 100 * 1024 * 1024;

    @Data
    public static class Inspection {
        private String mediaType;
        private String contentType;
        private String sha256;
        private Long durationMs;
        private Integer sampleRate;
        private Integer channels;
        private int width;
        private int height;
        private double focusScore;
        private String issues = "";
    }

    public Inspection inspect(String filename, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_FILE_BYTES) throw new ServiceException("文件不能为空，单文件不能超过 100 MB");
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        Inspection result = new Inspection();
        result.setSha256(sha256(bytes));
        if (AudioMedia.audio(filename)) return inspectAudio(extension, bytes.length, result, bytes, null);
        if (Arrays.asList("mp4", "mov").contains(extension)) {
            inspectVideo(bytes);
            result.setMediaType("video");
            result.setContentType("mov".equals(extension) ? "video/quicktime" : "video/mp4");
            result.setIssues("已通过容器结构检查；视频清晰度与内容完整性需人工播放抽检");
            return result;
        }
        if (!Arrays.asList("jpg", "jpeg", "png", "bmp").contains(extension))
            throw new ServiceException("仅支持 JPG、PNG、BMP 图片和 MP4、MOV 视频及 WAV、MP3、M4A、OGG、FLAC、WebM 音频");
        if (bytes.length > 25 * 1024 * 1024) throw new ServiceException("图片不能超过 25 MB");
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ServiceException("图片无法解码或文件内容与扩展名不符");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String expected = "jpg".equals(extension) ? "jpeg" : extension;
                if (!expected.equals(format)) throw new ServiceException("文件内容与扩展名不符");
                if ("jpeg".equals(format) && (bytes.length < 4 || bytes[bytes.length - 2] != (byte) 0xff || bytes[bytes.length - 1] != (byte) 0xd9))
                    throw new ServiceException("JPEG 文件缺少结束标记，可能已截断");
                if ("png".equals(format) && (bytes.length < 12 || !"IEND".equals(ascii(bytes, bytes.length - 8, 4))))
                    throw new ServiceException("PNG 文件缺少完整结束块");
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if ((long) width * height > 40000000L) throw new ServiceException("图片像素数不能超过 4000 万");
                List<String> warnings = new ArrayList<>();
                collectDecodeWarnings(reader, warnings);
                BufferedImage image = reader.read(0);
                if (image == null || !warnings.isEmpty()) throw new ServiceException("图片数据不完整或解码出现异常");
                result.setMediaType("image");
                result.setContentType("image/" + format);
                result.setWidth(width);
                result.setHeight(height);
                result.setFocusScore(focus(image));
                List<String> issues = new ArrayList<>();
                if (width < 64 || height < 64) issues.add("分辨率过低（短边小于 64 像素）");
                if (result.getFocusScore() < 40) issues.add("疑似模糊或低纹理，需人工确认");
                result.setIssues(String.join("；", issues));
                return result;
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new ServiceException("图片解码失败，文件可能损坏");
        }
    }

    /** Large files are inspected through seekable streams, without int offsets or whole-file byte arrays. */
    public Inspection inspectFile(String filename, java.nio.file.Path path) throws IOException {
        if (java.nio.file.Files.size(path) == 0) throw new ServiceException("文件不能为空");
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        Inspection result = new Inspection();
        if (AudioMedia.audio(filename)) {
            inspectAudio(extension, java.nio.file.Files.size(path), result, null, path);
            result.setSha256(DatasetFileIO.sha256(path));
            return result;
        }
        result.setSha256(DatasetFileIO.sha256(path));
        if (Arrays.asList("mp4", "mov").contains(extension)) {
            try (ImageInputStream file = new javax.imageio.stream.FileImageInputStream(path.toFile())) {
                boolean[] flags = new boolean[3]; scanBoxes(file, 0, file.length(), 0, flags, "vide");
                if (!flags[0] || !flags[1] || !flags[2]) throw new ServiceException("视频缺少文件标识、媒体内容或视频轨道");
            }
            result.setMediaType("video"); result.setContentType("mp4".equals(extension) ? "video/mp4" : "video/quicktime");
            result.setIssues("视频容器结构检查通过，内容可播放抽检"); return result;
        }
        if (!Arrays.asList("jpg", "jpeg", "png", "bmp").contains(extension)) throw new ServiceException("仅支持 JPG、PNG、BMP、MP4、MOV、WAV、MP3、M4A、OGG、FLAC、WebM 和 ZIP");
        try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(path.toFile(), "r")) {
            if (Arrays.asList("jpg", "jpeg").contains(extension)) {
                if (file.length() < 4) throw new ServiceException("JPEG 文件不完整");
                file.seek(file.length() - 2); if (file.readUnsignedShort() != 0xffd9) throw new ServiceException("JPEG 缺少结束标记");
            }
            if ("png".equals(extension)) {
                if (file.length() < 12) throw new ServiceException("PNG 文件不完整");
                file.seek(file.length() - 8); if (file.readInt() != 0x49454e44) throw new ServiceException("PNG 缺少结束块");
            }
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(path.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ServiceException("图片无法解码");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!("jpg".equals(extension) ? "jpeg" : extension).equals(format)) throw new ServiceException("文件格式与扩展名不符");
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if ((long) width * height > 40000000L) throw new ServiceException("图片像素超过 4000 万，请缩小分辨率后导入");
                List<String> warnings = new ArrayList<>();
                collectDecodeWarnings(reader, warnings);
                BufferedImage image = reader.read(0);
                if (image == null || !warnings.isEmpty()) throw new ServiceException("图片内容损坏或不完整");
                result.setMediaType("image"); result.setContentType("image/" + format); result.setWidth(width); result.setHeight(height);
                result.setFocusScore(focus(image));
                // Import checks format/integrity only; no automatic data-cleaning policy in this flow.
                return result;
            } finally { reader.dispose(); }
        }
    }

    private Inspection inspectAudio(String ext, long size, Inspection result, byte[] bytes, java.nio.file.Path path) {
        if (size > AudioMedia.LIMIT) throw new ServiceException("音频不能超过 25 MiB");
        try (ImageInputStream input = bytes == null ? new javax.imageio.stream.FileImageInputStream(path.toFile())
                : new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            if ("m4a".equals(ext)) {
                boolean[] flags = new boolean[4];
                scanBoxes(input, 0, size, 0, flags, "soun");
                AudioMedia.require(flags[0] && flags[1] && flags[2] && !flags[3]);
                result.setContentType("audio/mp4");
            } else {
                result.setContentType(AudioMedia.inspect(ext, input, size, result));
            }
            result.setMediaType("audio");
            return result;
        } catch (IOException | ServiceException ex) {
            throw new ServiceException("音频文件损坏、截断或内容与扩展名不符");
        }
    }

    private void scanBoxes(ImageInputStream file, long start, long end, int depth, boolean[] flags, String handler) throws IOException {
        if (depth > 8) throw new ServiceException("视频索引嵌套过深");
        long position = start;
        while (position < end) {
            if (end - position < 8) throw new ServiceException("视频块头不完整");
            file.seek(position); long size = Integer.toUnsignedLong(file.readInt()); byte[] typeBytes = new byte[4]; file.readFully(typeBytes);
            String type = new String(typeBytes, StandardCharsets.US_ASCII); int header = 8;
            if (size == 1) { if (end - position < 16) throw new ServiceException("视频块头不完整"); size = file.readLong(); header = 16; }
            else if (size == 0) size = end - position;
            if (size < header || size > end - position) throw new ServiceException("视频数据截断或块长度无效");
            if (depth == 0 && "ftyp".equals(type)) flags[0] = size >= header + 8;
            if (depth == 0 && "mdat".equals(type)) flags[1] |= size > header;
            if ("hdlr".equals(type) && size >= header + 12) {
                file.seek(position + header + 8); file.readFully(typeBytes); String track = new String(typeBytes, StandardCharsets.US_ASCII);
                flags[2] |= handler.equals(track);
                if (flags.length > 3) flags[3] |= "vide".equals(track);
            }
            if (Arrays.asList("moov", "trak", "mdia", "minf", "stbl").contains(type)) scanBoxes(file, position + header, position + size, depth + 1, flags, handler);
            position += size;
        }
    }

    private void inspectVideo(byte[] bytes) {
        boolean fileType = false, mediaData = false, videoTrack = false;
        long offset = 0;
        while (offset < bytes.length) {
            if (bytes.length - offset < 8) throw new ServiceException("视频块头不完整");
            int start = (int) offset;
            long size = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, start, 4).getInt());
            String type = ascii(bytes, start + 4, 4);
            int header = 8;
            if (size == 1) {
                if (bytes.length - offset < 16) throw new ServiceException("视频扩展块头不完整");
                size = ByteBuffer.wrap(bytes, start + 8, 8).getLong();
                header = 16;
            } else if (size == 0) size = bytes.length - offset;
            if (size < header || size > bytes.length - offset) throw new ServiceException("视频数据被截断或块长度无效");
            if ("ftyp".equals(type)) fileType = size >= 16;
            if ("mdat".equals(type)) mediaData |= size > header;
            if ("moov".equals(type)) videoTrack |= containsVideoTrack(bytes, start + header, (int) (offset + size), 0);
            offset += size;
        }
        if (!fileType || !mediaData || !videoTrack) throw new ServiceException("视频缺少文件标识、视频轨道或媒体数据，仅支持完整 MP4/MOV 文件");
    }

    private boolean containsVideoTrack(byte[] bytes, int start, int end, int depth) {
        if (depth > 5) return false;
        boolean video = false;
        while (start < end) {
            if (end - start < 8) throw new ServiceException("视频索引块不完整");
            long length = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, start, 4).getInt());
            if (length < 8 || length > end - start) throw new ServiceException("视频索引块长度无效");
            String type = ascii(bytes, start + 4, 4);
            if ("hdlr".equals(type) && length >= 20) video |= "vide".equals(ascii(bytes, start + 16, 4));
            if (Arrays.asList("trak", "mdia", "minf", "stbl").contains(type))
                video |= containsVideoTrack(bytes, start + 8, start + (int) length, depth + 1);
            start += (int) length;
        }
        return video;
    }

    private static String ascii(byte[] bytes, int start, int size) {
        return new String(bytes, start, size, StandardCharsets.US_ASCII);
    }

    private void collectDecodeWarnings(ImageReader reader, List<String> warnings) {
        reader.addIIOReadWarningListener((source, warning) -> {
            // These two JPEG notices describe color conversion. All structural/decoder warnings still fail validation.
            if (source instanceof JPEGImageReader
                && ("ICC profile is Perceptual, ignoring, treating as Display class".equals(warning)
                || "No embedded ICC color profile, defaulting to \"generic\" CMYK ICC profile. Colors may look incorrect.".equals(warning))) {
                return;
            }
            warnings.add(warning);
        });
    }

    private double focus(BufferedImage image) {
        int step = Math.max(1, Math.max(image.getWidth(), image.getHeight()) / 512);
        double sum = 0, square = 0;
        int count = 0;
        for (int y = step; y < image.getHeight() - step; y += step) {
            for (int x = step; x < image.getWidth() - step; x += step) {
                double value = gray(image.getRGB(x - step, y)) + gray(image.getRGB(x + step, y))
                    + gray(image.getRGB(x, y - step)) + gray(image.getRGB(x, y + step)) - 4 * gray(image.getRGB(x, y));
                sum += value; square += value * value; count++;
            }
        }
        return count == 0 ? 0 : Math.round(Math.max(0, square / count - Math.pow(sum / count, 2)) * 100.0) / 100.0;
    }

    private double gray(int rgb) {
        return ((rgb >> 16) & 255) * 0.299 + ((rgb >> 8) & 255) * 0.587 + (rgb & 255) * 0.114;
    }

    private String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder value = new StringBuilder();
            for (byte b : digest) value.append(String.format("%02x", b & 255));
            return value.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
