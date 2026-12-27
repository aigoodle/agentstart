package io.aigoodle.model.speech;

/** 供应商只接收内容，不负责下载用户链接、读取租户文件或持久化结果。 */
public interface SpeechModel {
    record Synthesis(String text, String voice, double speed, String format, String instructions) {
        public Synthesis {
            if (text == null || text.isBlank() || text.length() > 4096) {
                throw new IllegalArgumentException("朗读内容需为 1 至 4096 个字符");
            }
            if (!Double.isFinite(speed) || speed < 0.5 || speed > 1.5) {
                throw new IllegalArgumentException("语速应在 0.5 到 1.5 之间");
            }
            if (!"wav".equals(format) && !"mp3".equals(format)) {
                throw new IllegalArgumentException("仅支持 wav 或 mp3");
            }
            if (voice == null || voice.length() > 100 || instructions == null || instructions.length() > 1000) {
                throw new IllegalArgumentException("音色或朗读指令无效");
            }
        }

        public void requirePlainText() {
            if (!instructions.isBlank()) throw new IllegalArgumentException("该模型不支持朗读指令，请留空");
        }
    }

    record Transcription(byte[] data, String language) {
        public Transcription {
            if (language == null || !language.matches("([a-z]{2}(-[A-Z]{2})?)?")) {
                throw new IllegalArgumentException("语言请使用 zh、zh-CN 或 en-US 等格式");
            }
        }
    }

    default byte[] synthesize(Synthesis request) {
        throw new UnsupportedOperationException("该模型不支持合成");
    }

    default String transcribe(Transcription request) {
        throw new UnsupportedOperationException("该模型不支持转写");
    }
}
