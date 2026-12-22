package io.aigoodle.plugin.video;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.video.DigitalHumanCapabilities;
import io.aigoodle.model.video.VideoModelService;
import io.aigoodle.model.video.VideoNarrator;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** Bound to the current invocation only. Voice and image validation precede any paid request. */
record VideoNarration(VideoNarrator narrator, String text, String voice, double rate) {
    static String prepareNative(
            DigitalHumanCapabilities limits, Map<String, Object> params, String tenant, String owner, ArtifactService artifacts) {
        if (params.containsKey("narration")
                || !(params.remove("nativeSpeech") instanceof Map<?, ?> values)
                || !Set.of("text", "targetSeconds").containsAll(values.keySet())
                || !(values.get("text") instanceof String script)
                || script.isBlank())
            throw new IllegalArgumentException("AI 智能配音只需口播文案和可选的目标时长，请勿同时指定音轨或音色");
        String dialogue = script.strip();
        int length = dialogue.codePointCount(0, dialogue.length());
        if (length > limits.maxCharacters())
            throw new IllegalArgumentException("当前模型 AI 配音单段最多 " + limits.maxCharacters() + " 字，请分段生成或切换模型");
        int seconds = Math.max(limits.minSeconds(), (int) Math.ceil(length / 4.0 + 0.5));
        if (values.containsKey("targetSeconds")) {
            double target;
            try {
                target = Double.parseDouble(String.valueOf(values.get("targetSeconds")));
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("AI 配音目标时长无效");
            }
            if (!Double.isFinite(target) || target != 0 && (target < limits.minSeconds() || target > limits.maxSeconds() + 0.05 || length > target * 6))
                throw new IllegalArgumentException("当前模型口播需为 " + limits.minSeconds() + " 至 " + limits.maxSeconds() + " 秒，请调整区间或精简文案");
            if (target > 0) seconds = (int) Math.round(target);
        }
        prepareFirstFrame(params, tenant, owner, artifacts);
        params.put("duration", seconds);
        return "\n人物在" + seconds + "秒内完整说出以下唯一台词，不朗读表演说明，不增删或重复台词。人物说：" + JsonUtils.toJson(dialogue);
    }

    static VideoNarration prepare(
            Map<String, Object> params,
            String tenant,
            String owner,
            VideoModelService models,
            ArtifactService artifacts) {
        if (!(params.remove("narration") instanceof Map<?, ?> values)
                || !Set.of("modelId", "text", "voice", "rate").containsAll(values.keySet())
                || !(values.get("modelId") instanceof String id)
                || id.isBlank()
                || !(values.get("text") instanceof String script)
                || script.isBlank()
                || script.length() > 200) throw new IllegalArgumentException("请选择配音模型并填写 1 至 200 字的单段口播文案");
        var narrator = models.narrator(tenant, id);
        Object selected = values.containsKey("voice") ? values.get("voice") : narrator.defaultVoice();
        if (!(selected instanceof String voice) || voice.isBlank() || !narrator.voices().contains(voice))
            throw new IllegalArgumentException("请选择支持的口播音色");
        double rate;
        try {
            rate = values.containsKey("rate") ? Double.parseDouble(String.valueOf(values.get("rate"))) : 1;
        } catch (NumberFormatException invalid) {
            rate = Double.NaN;
        }
        if (!Double.isFinite(rate) || rate < 0.5 || rate > 1.5)
            throw new IllegalArgumentException("口播语速必须在 0.5 到 1.5 倍之间");
        prepareFirstFrame(params, tenant, owner, artifacts);
        params.remove("duration"); // Use the measured audio duration, including any pauses.
        return new VideoNarration(narrator, script.trim(), voice, rate);
    }

    static void prepareFirstFrame(
            Map<String, Object> params, String tenant, String owner, ArtifactService artifacts) {
        // Keep the image inside the trusted execution boundary, including when object storage
        // is on a private network. Do not persist its base64 data in the invocation or task.
        if (artifacts == null
                || !(params.get("img_url") instanceof Map<?, ?> image)
                || !(image.get("artifactId") instanceof String artifactId)
                || artifactId.isBlank()) throw new IllegalArgumentException("请上传首帧图片或选择已存储的图片成果");
        var file = artifacts.get(tenant, owner, artifactId);
        if (!"READY".equals(file.status())
                || !"image".equals(file.kind())
                || !Set.of("image/jpeg", "image/png", "image/webp").contains(file.mimeType())
                || file.byteSize() <= 0
                || file.byteSize() > 5 * 1024 * 1024)
            throw new IllegalArgumentException("请选择已就绪且不超过 5 MB 的 JPG、PNG 或 WebP 首帧图片");
        try (var stream = artifacts.open(tenant, owner, artifactId, 0, file.byteSize())) {
            byte[] bytes = stream.readNBytes((int) file.byteSize());
            if (bytes.length != file.byteSize()) throw new IOException();
            params.put(
                    "img_url",
                    "data:" + file.mimeType() + ";base64," + Base64.getEncoder().encodeToString(bytes));
        } catch (IOException failure) {
            throw new IllegalArgumentException("无法读取完整首帧图片");
        }
    }

    VideoNarrator.Audio synthesize() {
        return narrator.synthesize(text, voice, rate);
    }

    @Override
    public String toString() {
        return "VideoNarration[voice=" + voice + ", rate=" + rate + "]";
    }
}
