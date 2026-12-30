package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class AudioMedia {
    static final long LIMIT = DatasetFileIO.FOUR_GIB;

    static boolean audio(String name) {
        return name != null && name.matches("(?i).+\\.(wav|mp3|m4a|ogg|flac|webm)$");
    }

    static void check(String task, String name, String format) {
        boolean sound = AnnotationTaskType.isAudioCode(task);
        if (sound && "yolo".equalsIgnoreCase(format)) throw new ServiceException("音频数据集不支持小模型检测框标注导入");
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) return;
        if (sound && !audio(name)) throw new ServiceException("音频数据集仅支持上传 WAV、MP3、M4A、OGG、FLAC、WebM 音频文件");
        if (!sound && audio(name)) throw new ServiceException("视觉数据集仅支持图片和视频文件，音频文件请导入音频数据集");
    }

    static void require(boolean valid) {
        if (!valid) throw new ServiceException("音频文件损坏、截断或内容与扩展名不符");
    }

    static String inspect(String ext, ImageInputStream input, long size, SampleMediaInspector.Inspection result) throws IOException {
        switch (ext) {
            case "wav":
                require(input.readInt() == 0x52494646);
                input.setByteOrder(ByteOrder.LITTLE_ENDIAN);
                long riffPayload = input.readUnsignedInt();
                long end = riffPayload == 0xFFFFFFFFL ? size : Math.min(size, riffPayload + 8);
                require(end >= 12 && end <= size && input.readInt() == 0x45564157);
                long rate = 0, data = 0;
                for (long pos = 12; pos < end;) {
                    require(end - pos >= 8);
                    input.seek(pos);
                    int chunk = input.readInt();
                    long length = input.readUnsignedInt();
                    require(length <= end - pos - 8);
                    if (chunk == 0x20746d66) {
                        require(length >= 16 && input.readUnsignedShort() > 0);
                        result.setChannels(input.readUnsignedShort());
                        result.setSampleRate(input.readInt());
                        rate = input.readUnsignedInt();
                        require(result.getChannels() > 0 && result.getChannels() <= 127 && result.getSampleRate() > 0);
                    } else if (chunk == 0x61746164) data += length;
                    pos += 8 + length + (length & 1);
                }
                require(rate > 0 && data > 0);
                result.setDurationMs(data * 1000 / rate);
                return "audio/wav";
            case "flac":
                require(input.readInt() == 0x664c6143 && (input.readInt() & 0x7fffffff) == 34 && size >= 42);
                input.seek(18);
                long info = input.readLong();
                int hz = (int) (info >>> 44);
                require(hz > 0);
                result.setSampleRate(hz);
                result.setChannels((int) ((info >>> 41) & 7) + 1);
                long samples = info & 0xfffffffffL;
                if (samples > 0) result.setDurationMs(samples * 1000 / hz);
                return "audio/flac";
            case "mp3":
                int frame = input.readInt();
                if ((frame >>> 8) == 0x494433) {
                    require((frame & 255) >= 2 && (frame & 255) <= 4);
                    input.seek(6);
                    int length = 0;
                    for (int index = 0; index < 4; index++) {
                        int value = input.readUnsignedByte();
                        require(value < 128);
                        length = length * 128 + value;
                    }
                    require(size >= length + 14);
                    input.seek(length + 10);
                    frame = input.readInt();
                }
                require((frame >>> 21) == 2047 && ((frame >>> 19) & 3) != 1 && ((frame >>> 17) & 3) != 0
                    && ((frame >>> 12) & 15) != 15 && ((frame >>> 10) & 3) != 3);
                return "audio/mpeg";
            case "ogg":
                require(input.readInt() == 0x4f676753 && input.readUnsignedByte() == 0);
                input.seek(26);
                int count = input.readUnsignedByte(), payload = 0;
                for (int index = 0; index < count; index++) payload += input.readUnsignedByte();
                require(payload > 0 && 27 + count + payload <= size);
                return "audio/ogg";
            case "webm":
                require(size >= 16 && input.readInt() == 0x1a45dfa3);
                byte[] header = new byte[(int) Math.min(60, size - 4)];
                input.readFully(header);
                require(new String(header, StandardCharsets.US_ASCII).contains("webm"));
                return "audio/webm";
            default: throw new ServiceException("不支持的音频格式");
        }
    }
}
