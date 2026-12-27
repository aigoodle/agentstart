package io.aigoodle.model.provider.qwen;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.provider.builtin.*;
import io.aigoodle.model.video.VideoModel;
import java.util.*;

/** Preserves Qwen chat/embedding support and adds Qwen image generation and Wan video through the same provider identity. */
public final class QwenModelProvider extends OpenAiCompatibleModelProvider {
    public QwenModelProvider() {
        super("qwen", "阿里百炼 / Qwen / Wan", "https://dashscope.aliyuncs.com/compatible-mode/v1", models());
    }

    private static List<PredefinedModel> models() {
        var models = new ArrayList<>(BuiltinModelProviders.qwen().predefinedModels());
        models.add(PredefinedModel.builder()
                .model("wan2.6-t2v")
                .label("Wan 2.6 文生视频")
                .modelType(ModelType.VIDEO)
                .build());
        for (String name : List.of("wan2.6-i2v", "wan2.6-i2v-flash")) {
            models.add(PredefinedModel.builder()
                    .model(name)
                    .label(name + " 图生视频")
                    .modelType(ModelType.VIDEO)
                    .build());
        }
        for (String model : List.of("qwen-image-2.0", "qwen-image-2.0-pro", "qwen-image-3.0", "qwen-image-3.0-pro")) {
            models.add(PredefinedModel.builder()
                    .model(model)
                    .label(model)
                    .modelType(ModelType.IMAGE)
                    .build());
        }
        models.add(PredefinedModel.builder()
                .model("qwen3-tts-flash")
                .label("Qwen3 TTS Flash")
                .modelType(ModelType.TTS)
                .build());
        return models;
    }

    @Override
    public io.aigoodle.model.speech.SpeechModel createSpeechModel(ModelEndpoint endpoint) {
        requireApiKey(endpoint);
        return new QwenVideoNarrator(endpoint);
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.LLM, ModelType.TEXT_EMBEDDING, ModelType.IMAGE, ModelType.VIDEO, ModelType.TTS);
    }

    @Override
    public io.aigoodle.model.image.ImageModel createImageModel(ModelEndpoint endpoint) {
        return new QwenImageModel(endpoint);
    }

    @Override
    public VideoModel createVideoModel(ModelEndpoint endpoint) {
        return new WanVideoModel(endpoint);
    }

    @Override
    public io.aigoodle.model.video.VideoNarrator createVideoNarrator(ModelEndpoint endpoint) {
        return new QwenVideoNarrator(endpoint);
    }
}
