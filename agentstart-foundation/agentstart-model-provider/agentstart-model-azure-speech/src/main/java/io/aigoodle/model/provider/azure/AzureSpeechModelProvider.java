package io.aigoodle.model.provider.azure;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.AbstractModelProvider;
import io.aigoodle.model.provider.CredentialField;
import io.aigoodle.model.provider.CredentialSchema;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.PredefinedModel;
import io.aigoodle.model.speech.SpeechModel;
import java.util.List;
import java.util.Set;

public final class AzureSpeechModelProvider extends AbstractModelProvider {
    private static final List<PredefinedModel> MODELS = List.of(
            PredefinedModel.builder()
                    .model("azure-neural-tts")
                    .label("Azure 神经语音合成")
                    .modelType(ModelType.TTS)
                    .build(),
            PredefinedModel.builder()
                    .model("azure-speech-to-text")
                    .label("Azure 短音频转写")
                    .modelType(ModelType.SPEECH2TEXT)
                    .build());

    @Override
    public String getName() {
        return "azure-speech";
    }

    @Override
    public String getLabel() {
        return "微软 Azure Speech";
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.TTS, ModelType.SPEECH2TEXT);
    }

    @Override
    public CredentialSchema credentialSchema() {
        return CredentialSchema.of(
                CredentialField.secret("apiKey", "Speech 资源密钥", true),
                CredentialField.text("region", "资源区域，如 eastasia", true));
    }

    @Override
    public List<PredefinedModel> predefinedModels() {
        return MODELS;
    }

    @Override
    public SpeechModel createSpeechModel(ModelEndpoint endpoint) {
        requireApiKey(endpoint);
        if (MODELS.stream()
                .noneMatch(row -> row.getModelType() == endpoint.getModelType()
                        && row.getModel().equals(endpoint.getModelName()))) {
            throw new IllegalArgumentException("请选择 Azure Speech 预置语音模型");
        }
        return new AzureSpeechModel(endpoint.getApiKey(), endpoint.property("region"));
    }
}
