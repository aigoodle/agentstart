package io.aigoodle.model.video;

public record DigitalHumanCapabilities(boolean nativeSpeech, boolean fixedVoice, int minSeconds, int maxSeconds) {
    public static final DigitalHumanCapabilities NONE = new DigitalHumanCapabilities(false, false, 0, 0);

    public DigitalHumanCapabilities {
        if ((nativeSpeech || fixedVoice) && (minSeconds < 1 || minSeconds > maxSeconds))
            throw new IllegalArgumentException("数字人视频时长范围无效");
    }

    public int maxCharacters() {
        return Math.max(0, maxSeconds * 4 - 2);
    }

    public void requireMode(boolean smart, String name) {
        if (!nativeSpeech && !fixedVoice)
            throw new IllegalArgumentException(name + " 不支持数字人口播，请选择支持人物首帧和配音的视频模型");
        if (smart && !nativeSpeech)
            throw new IllegalArgumentException(name + " 不支持 AI 智能配音，请选择指定音色或更换视频模型");
        if (!smart && !fixedVoice)
            throw new IllegalArgumentException(name + " 不支持外部音轨，请改用 AI 智能配音或更换视频模型");
    }
}
