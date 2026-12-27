package io.aigoodle.model.speech;

import io.aigoodle.model.video.VideoNarrator;

/** 让已有视频配音供应商复用 WAV 合成实现，不经视频任务或临时链接作为插件输出。 */
public interface WavNarrator extends VideoNarrator, SpeechModel {
    byte[] synthesizeWav(String text, String voice, double speed);

    @Override
    default byte[] synthesize(Synthesis request) {
        request.requirePlainText();
        if (!"wav".equals(request.format())) throw new IllegalArgumentException("该模型仅支持 WAV 格式");
        String voice = request.voice().isBlank() ? defaultVoice() : request.voice();
        if (!voices().contains(voice)) throw new IllegalArgumentException("该语音模型不支持此音色");
        try {
            return synthesizeWav(request.text(), voice, request.speed());
        } catch (VideoNarrator.Failure failed) {
            throw new IllegalArgumentException(failed.problem().speechMessage());
        }
    }
}
