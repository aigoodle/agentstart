package io.aigoodle.model.provider.azure;

import io.aigoodle.common.util.AudioFormat;
import io.aigoodle.model.speech.SpeechHttp;
import io.aigoodle.model.speech.SpeechModel;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

final class AzureSpeechModel implements SpeechModel {
    private static final Pattern VOICE = Pattern.compile("([a-z]{2}-[A-Z]{2})-[a-zA-Z0-9-]+Neural");
    private final String key;
    private final String region;

    AzureSpeechModel(String key, String region) {
        if (region == null || !region.matches("[a-z][a-z0-9]{1,40}")) {
            throw new IllegalArgumentException("请填写 Azure 资源区域代码，如 eastasia");
        }
        this.key = key;
        this.region = region;
    }

    @Override
    public byte[] synthesize(Synthesis request) {
        return SpeechHttp.audio(synthesisRequest(request));
    }

    HttpRequest synthesisRequest(Synthesis request) {
        String format =
                request.format().equals("wav") ? "riff-16khz-16bit-mono-pcm" : "audio-24khz-96kbitrate-mono-mp3";
        return SpeechHttp.request(
                        "https://" + region + ".tts.speech.microsoft.com/cognitiveservices/v1", "application/ssml+xml")
                .header("Ocp-Apim-Subscription-Key", key)
                .header("User-Agent", "AgentStart")
                .header("X-Microsoft-OutputFormat", format)
                .POST(BodyPublishers.ofString(ssml(request)))
                .build();
    }

    static String ssml(Synthesis request) {
        request.requirePlainText();
        String voice = request.voice().isBlank() ? "zh-CN-XiaoxiaoNeural" : request.voice();
        var match = VOICE.matcher(voice);
        if (!match.matches()) throw new IllegalArgumentException("请填写 Azure 音色，如 zh-CN-XiaoxiaoNeural");
        // 仅允许纯文本。不能让提示词中的标签注入 SSML 音源。
        long percent = Math.round((request.speed() - 1) * 100);
        String rate = (percent >= 0 ? "+" : "") + percent + "%";
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='"
                + match.group(1) + "'><voice name='" + voice + "'><prosody rate='" + rate + "'>"
                + HtmlUtils.htmlEscape(request.text(), "UTF-8") + "</prosody></voice></speak>";
    }

    @Override
    public String transcribe(Transcription request) {
        var response = SpeechHttp.json(recognitionRequest(request));
        if ("Success".equals(response.get("RecognitionStatus")) && response.get("DisplayText") instanceof String text) {
            return text;
        }
        throw new IllegalStateException("Azure 未识别到有效语音，请检查录音与语言");
    }

    HttpRequest recognitionRequest(Transcription request) {
        String language = request.language().isBlank() ? "zh-CN" : request.language();
        if (language.length() != 5) throw new IllegalArgumentException("Azure 识别语言需要地区，如 zh-CN");
        validatePcm(request);
        String url = "https://" + region + ".stt.speech.microsoft.com/speech/recognition/conversation/"
                + "cognitiveservices/v1?language=" + language + "&format=simple";
        return SpeechHttp.request(url, "audio/wav; codecs=audio/pcm; samplerate=16000")
                .header("Ocp-Apim-Subscription-Key", key)
                .POST(BodyPublishers.ofByteArray(request.data()))
                .build();
    }

    // 逐块读取而非假设 WAV 头固定为 44 字节。拒绝截断、重复数据块与伪造的时长。
    private static void validatePcm(Transcription request) {
        var error = new IllegalArgumentException("Azure 短音频要求 60 秒以内、16 kHz、16 位单声道 PCM WAV");
        if (AudioFormat.detect(request.data()) != AudioFormat.WAV) throw error;
        var data = ByteBuffer.wrap(request.data()).order(ByteOrder.LITTLE_ENDIAN);
        if (data.getInt(4) != data.limit() - 8) throw error;
        data.position(12);
        boolean pcm = false;
        boolean audio = false;
        while (data.remaining() >= 8) {
            int tag = data.getInt();
            int size = data.getInt();
            int start = data.position();
            if (size < 0 || size > data.remaining() - (size & 1)) throw error;
            if (tag == 0x20746d66) { // fmt
                if (pcm
                        || size < 16
                        || data.getShort() != 1
                        || data.getShort() != 1
                        || data.getInt() != 16000
                        || data.getInt() != 32000
                        || data.getShort() != 2
                        || data.getShort() != 16) throw error;
                pcm = true;
            } else if (tag == 0x61746164) { // data
                if (!pcm || audio || size < 2 || size % 2 != 0 || size > 60 * 32000) throw error;
                audio = true;
            }
            data.position(start + size + (size & 1));
        }
        if (!audio || data.hasRemaining()) throw error;
    }
}
