package io.aigoodle.model.provider.azure;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.model.speech.SpeechModel.Synthesis;
import io.aigoodle.model.speech.SpeechModel.Transcription;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class AzureSpeechModelTest {
    private final AzureSpeechModel model = new AzureSpeechModel("local-key", "eastasia");

    @Test
    void usesRegionalHostAndEscapesUntrustedSsml() {
        var request = new Synthesis("一 & 二 <audio/>", "", 1.2, "mp3", "");
        var http = model.synthesisRequest(request);
        assertThat(http.uri().getHost()).isEqualTo("eastasia.tts.speech.microsoft.com");
        assertThat(http.headers().firstValue("X-Microsoft-OutputFormat")).contains("audio-24khz-96kbitrate-mono-mp3");
        assertThat(AzureSpeechModel.ssml(request)).contains("zh-CN-XiaoxiaoNeural", "+20%", "一 &amp; 二 &lt;audio/&gt;");
        assertThatThrownBy(() -> new AzureSpeechModel("key", "eastasia.example"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> model.synthesisRequest(new Synthesis("测试", "a'/>", 1, "wav", "")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> model.synthesisRequest(new Synthesis("测试", "", 1, "wav", "style")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checksActualPcmChunksBeforeSending() {
        byte[] minute = wav(60 * 32000);
        var http = model.recognitionRequest(new Transcription(minute, ""));
        assertThat(http.uri().getHost()).isEqualTo("eastasia.stt.speech.microsoft.com");
        assertThat(http.uri().getQuery()).contains("language=zh-CN");
        assertThatThrownBy(() -> model.recognitionRequest(new Transcription(wav(60 * 32000 + 2), "en-US")))
                .hasMessageContaining("60 秒");
        minute[24] = 0;
        assertThatThrownBy(() -> model.recognitionRequest(new Transcription(minute, "zh-CN")))
                .hasMessageContaining("16 kHz");
        var truncated = wav(32000);
        truncated[43] = 1;
        assertThatThrownBy(() -> model.recognitionRequest(new Transcription(truncated, "zh-CN")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] wav(int size) {
        return ByteBuffer.allocate(size + 44)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".getBytes())
                .putInt(36 + size)
                .put("WAVEfmt ".getBytes())
                .putInt(16)
                .putShort((short) 1)
                .putShort((short) 1)
                .putInt(16000)
                .putInt(32000)
                .putShort((short) 2)
                .putShort((short) 16)
                .put("data".getBytes())
                .putInt(size)
                .array();
    }
}
