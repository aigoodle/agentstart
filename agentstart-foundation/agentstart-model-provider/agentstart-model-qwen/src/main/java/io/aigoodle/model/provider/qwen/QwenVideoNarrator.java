package io.aigoodle.model.provider.qwen;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.VideoHttpTransport;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

/** Non-streaming DashScope TTS. The temporary WAV is only used to drive the current video. */
final class QwenVideoNarrator implements io.aigoodle.model.speech.WavNarrator {
    private static final Set<String> VOICES = Set.of(
            "Cherry", "Serena", "Ethan", "Maia", "Moon", "Kai", "Mia", "Nofish", "Nini", "Seren",
            "Neil", "Elias", "Andre", "Bellona", "Ryan", "Katerina", "Radio Gol",
            "Eldric Sage", "Vincent", "Arthur", "Chelsie", "Momo", "Vivian", "Bella", "Mochi", "Bunny", "Pip", "Stella",
            "Kiki", "Rocky", "Sunny", "Eric", "Jada", "Dylan", "Roy", "Peter", "Li", "Marcus",
            "Jennifer", "Aiden", "Ono Anna", "Sohee", "Bodega", "Sonrisa", "Alek", "Dolce", "Lenn", "Emilien");

    @Override
    public Set<String> voices() {
        return VOICES;
    }

    @Override
    public String defaultVoice() {
        return "Cherry";
    }

    private static final String MODEL = "qwen3-tts-flash";
    private static final int MAX_AUDIO_BYTES = 15 * 1024 * 1024;
    private final VideoHttpTransport http;
    private final ToDoubleFunction<URI> measure;

    QwenVideoNarrator(ModelEndpoint endpoint) {
        this(endpoint, QwenVideoNarrator::downloadDuration);
    }

    QwenVideoNarrator(ModelEndpoint endpoint, ToDoubleFunction<URI> measure) {
        if (endpoint.getModelType() != ModelType.TTS || !MODEL.equals(endpoint.getModelName()))
            throw new IllegalArgumentException("语音合成请选择 " + MODEL);
        String base = endpoint.resolveBaseUrl("https://dashscope.aliyuncs.com")
                .replaceAll("/+$", "")
                .replaceAll("/(?:compatible-mode|api)/v1$", "");
        this.http = new VideoHttpTransport(base + "/api/v1", endpoint.getApiKey());
        this.measure = measure;
    }

    @Override
    public Audio synthesize(String text, String voice, double rate) {
        var source = requestWav(text, voice, rate);
        return new Audio(source.toString(), measure.applyAsDouble(source));
    }

    @Override
    public byte[] synthesizeWav(String text, String voice, double speed) {
        byte[] data = downloadWav(requestWav(text, voice, speed));
        wavDuration(data);
        return data;
    }

    private URI requestWav(String text, String voice, double rate) {
        if (rate != 1.0) throw new IllegalArgumentException("当前配音模型仅支持常速");
        var input = Map.of("text", text, "voice", voice, "language_type", "Auto");
        Map<String, Object> response;
        try {
            response = http.call(
                    "POST",
                    "services/aigc/multimodal-generation/generation",
                    Map.of("model", MODEL, "input", input),
                    Map.of());
        } catch (io.aigoodle.model.video.VideoSubmissionRejectedException rejected) {
            throw new Failure(switch (rejected.getCode()) {
                case "video_http_404" -> Problem.MODEL;
                case "video_http_401", "video_http_403" -> Problem.PERMISSION;
                case "video_http_429" -> Problem.LIMIT;
                default -> Problem.REJECTED;
            });
        } catch (RuntimeException failed) {
            throw new Failure(Problem.CONNECTION);
        }
        if (response.get("code") instanceof String code && !code.isBlank()
                || !(response.get("output") instanceof Map<?, ?> output)
                || (output.get("finish_reason") instanceof String reason && !"stop".equals(reason))
                || !(output.get("audio") instanceof Map<?, ?> audio)
                || !(audio.get("url") instanceof String url)) throw new Failure(Problem.RESPONSE);
        return trustedAudio(url);
    }

    // DashScope can return http signed links. Fetch by HTTPS only, never follow redirects,
    // and don't echo invalid links (including the OSS query signature) in exceptions.
    static URI trustedAudio(String value) {
        try {
            var uri = URI.create(value.replaceFirst("^http://", "https://"));
            if (value.length() <= 8192
                    && "https".equals(uri.getScheme())
                    && uri.getPort() == -1
                    && uri.getUserInfo() == null
                    && uri.getFragment() == null
                    && uri.getHost() != null
                    && uri.getHost().matches("dashscope-result-[a-z0-9-]+\\.oss-[a-z0-9-]+\\.aliyuncs\\.com")
                    && uri.getPath().endsWith(".wav")) return uri;
        } catch (IllegalArgumentException invalid) {
            // Ignore the parser's error message because it includes the URL.
        }
        throw new Failure(Problem.ADDRESS);
    }

    private static double downloadDuration(URI source) {
        return wavDuration(downloadWav(source));
    }

    private static byte[] downloadWav(URI source) {
        try {
            var connection = (HttpURLConnection) source.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            try {
                if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > MAX_AUDIO_BYTES)
                    throw new IOException();
                try (var body = connection.getInputStream()) {
                    var data = body.readNBytes(MAX_AUDIO_BYTES + 1);
                    long expected = connection.getContentLengthLong();
                    if (expected >= 0 && expected != data.length) throw new IOException();
                    return data;
                }
            } finally {
                connection.disconnect();
            }
        } catch (IOException failure) {
            throw new Failure(Problem.DOWNLOAD);
        }
    }

    static double wavDuration(byte[] data) {
        try {
            if (data.length > MAX_AUDIO_BYTES) throw new IOException();
            // DashScope also serves finalized PCM with streaming size sentinels.
            // Only normalize the observed fixed-layout header, never arbitrary truncated WAVs.
            if (data.length > 44) {
                var bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                if (bytes.getInt(4) == 0x7fffffbf && bytes.getInt(40) == 0x7fffff9b
                        && bytes.getInt(12) == 0x20746d66 && bytes.getInt(16) == 16
                        && bytes.getShort(20) == 1 && bytes.getInt(36) == 0x61746164) {
                    int frameSize = Short.toUnsignedInt(bytes.getShort(32));
                    if (frameSize == 0 || (data.length - 44) % frameSize != 0) throw new IOException();
                    data = data.clone();
                    ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                            .putInt(4, data.length - 8)
                            .putInt(40, data.length - 44);
                }
            }
            var info = AudioSystem.getAudioFileFormat(new ByteArrayInputStream(data));
            var format = info.getFormat();
            if (!AudioFileFormat.Type.WAVE.equals(info.getType())
                    || !Set.of(AudioFormat.Encoding.PCM_SIGNED, AudioFormat.Encoding.PCM_UNSIGNED)
                            .contains(format.getEncoding())
                    || info.getFrameLength() <= 0
                    || info.getByteLength() != data.length
                    || format.getFrameSize() <= 0
                    || (long) info.getFrameLength() * format.getFrameSize() > data.length - 44
                    || !(format.getFrameRate() > 0)) throw new IOException();
            return info.getFrameLength() / (double) format.getFrameRate();
        } catch (IOException | UnsupportedAudioFileException failure) {
            throw new Failure(Problem.FORMAT);
        }
    }
}
