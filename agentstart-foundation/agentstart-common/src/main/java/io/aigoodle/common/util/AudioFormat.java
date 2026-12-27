package io.aigoodle.common.util;

import java.nio.charset.StandardCharsets;

/** 上传、转写与合成共用的容器白名单。忽略客户端文件扩展名和 MIME 声明。 */
public enum AudioFormat {
    WAV("audio/wav"),
    MP3("audio/mpeg"),
    FLAC("audio/flac"),
    M4A("audio/mp4"),
    WEBM("audio/webm");

    public static final int MAX_BYTES = 20 * 1024 * 1024;
    private final String mime;

    AudioFormat(String mime) {
        this.mime = mime;
    }

    public String mime() {
        return mime;
    }

    public String extension() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public static AudioFormat detect(byte[] data) {
        if (data == null || data.length < 12 || data.length > MAX_BYTES) {
            throw new IllegalArgumentException("音频为空、损坏或超过 20 MiB");
        }
        if (starts(data, 0, "RIFF") && starts(data, 8, "WAVE") && data.length > 44) return WAV;
        if (starts(data, 0, "ID3") || (data[0] == -1 && (data[1] & 0xe6) == 0xe2)) return MP3;
        if (starts(data, 0, "fLaC")) return FLAC;
        if (starts(data, 4, "ftyp") && (starts(data, 8, "M4A ") || starts(data, 8, "isom") || starts(data, 8, "mp42")))
            return M4A;
        if (data[0] == 0x1a
                && data[1] == 0x45
                && data[2] == -33
                && data[3] == -93
                && new String(data, 0, Math.min(256, data.length), StandardCharsets.ISO_8859_1).contains("webm"))
            return WEBM;
        throw new IllegalArgumentException("无法识别音频，请使用 WAV、MP3、FLAC、M4A 或 WebM");
    }

    private static boolean starts(byte[] data, int offset, String value) {
        for (int i = 0; i < value.length(); i++) {
            if (data[offset + i] != value.charAt(i)) return false;
        }
        return true;
    }
}
