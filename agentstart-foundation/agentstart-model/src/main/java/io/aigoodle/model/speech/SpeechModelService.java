package io.aigoodle.model.speech;

import io.aigoodle.common.util.AudioFormat;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.ModelService;
import java.util.Map;

/** 节点与工具均通过已注册的租户模型调用。参数中不能覆盖地址或密钥。 */
public class SpeechModelService {
    private final ModelService models;
    private final ModelProviderRegistry providers;

    public SpeechModelService(ModelService models, ModelProviderRegistry providers) {
        this.models = models;
        this.providers = providers;
    }

    public byte[] synthesize(String tenant, Map<?, ?> reference, SpeechModel.Synthesis request) {
        var bytes = resolve(tenant, ModelType.TTS, reference).synthesize(request);
        if (!AudioFormat.detect(bytes).extension().equals(request.format())) {
            throw new IllegalStateException("合成结果与请求的音频格式不一致");
        }
        return bytes;
    }

    public String transcribe(String tenant, Map<?, ?> reference, SpeechModel.Transcription request) {
        AudioFormat.detect(request.data());
        String text = resolve(tenant, ModelType.SPEECH2TEXT, reference).transcribe(request);
        if (text == null || text.isBlank()) throw new IllegalStateException("没有识别到有效语音");
        return text.strip();
    }

    private SpeechModel resolve(String tenant, ModelType type, Map<?, ?> reference) {
        if (reference.isEmpty()) {
            var row = models.previewDefault(tenant, type);
            if (row == null) throw new IllegalArgumentException("请先配置 " + type + " 语音模型");
            reference = Map.of("providerName", row.getProviderName(), "modelName", row.getModelName());
        }
        if (reference.get("modelType") != null
                && !type.name().equalsIgnoreCase(reference.get("modelType").toString())) {
            throw new IllegalArgumentException("语音模型类型不匹配");
        }
        var row = models.previewSelection(tenant, type, reference);
        return providers.resolve(tenant, row.getProviderName(), type).createSpeechModel(models.resolveEndpoint(row));
    }
}
