package io.aigoodle.model.provider.builtin;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.video.VideoNarrator;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

final class VllmNarrator implements VideoNarrator.InlineWav, io.aigoodle.model.speech.WavNarrator {
    private static final int MAX_BYTES = 2_000_000;
    private static final Set<String> VOICES =
            Set.of("Serena", "Vivian", "Uncle_Fu", "Dylan", "Eric", "Ryan", "Aiden", "Ono_Anna", "Sohee");

    private final HttpClient http;
    private final URI uri;
    private final String token;

    VllmNarrator(HttpClient http, String base, String token) {
        this.http = http;
        this.uri = URI.create(base.replaceAll("/+$", "") + "/audio/speech");
        this.token = token;
        if (!Set.of("127.0.0.1", "localhost", "[::1]").contains(String.valueOf(uri.getHost()))
                || !Set.of("http", "https").contains(uri.getScheme())
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) throw new Failure(Problem.ADDRESS);
    }

    @Override
    public Set<String> voices() {
        return VOICES;
    }

    @Override
    public String defaultVoice() {
        return "Serena";
    }

    @Override
    public Audio synthesize(String text, String voice, double rate) {
        var wav = requestWav(text, voice, rate);
        return new Audio("data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav.data()), wav.seconds());
    }

    @Override
    public byte[] synthesizeWav(String text, String voice, double speed) {
        return requestWav(text, voice, speed).data();
    }

    private record Wav(byte[] data, double seconds) {}

    private Wav requestWav(String text, String voice, double rate) {
        if (text == null
                || text.isBlank()
                || voice == null
                || !VOICES.contains(voice)
                || !Double.isFinite(rate)
                || rate < 0.5
                || rate > 1.5) throw new Failure(Problem.REJECTED);
        var payload =
                Map.of("model", "qwen3-tts", "input", text, "voice", voice, "speed", rate, "response_format", "wav");
        var request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMinutes(5))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(payload)))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200)
                    throw new Failure(
                            switch (response.statusCode()) {
                                case 401, 403 -> Problem.PERMISSION;
                                case 404 -> Problem.MODEL;
                                case 429 -> Problem.LIMIT;
                                default -> Problem.REJECTED;
                            });
                var bytes = stream.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new Failure(Problem.FORMAT);
                try (var audio = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
                    var format = audio.getFormat();
                    if (format.getChannels() != 1 || audio.getFrameLength() <= 0 || format.getFrameRate() <= 0)
                        throw new Failure(Problem.FORMAT);
                    return new Wav(bytes,
                            audio.getFrameLength() / (double) format.getFrameRate());
                }
            }
        } catch (UnsupportedAudioFileException e) {
            throw new Failure(Problem.FORMAT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(Problem.CONNECTION);
        } catch (IOException e) {
            throw new Failure(Problem.CONNECTION);
        }
    }
}
