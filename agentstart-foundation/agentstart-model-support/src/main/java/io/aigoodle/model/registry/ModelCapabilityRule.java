package io.aigoodle.model.registry;

import io.aigoodle.model.enums.ModelFeature;
import java.util.Locale;
import java.util.Set;

/** 按供应商和模型精确替换聊天能力。空集合显式关闭所有可选能力。 */
public record ModelCapabilityRule(String provider, String model, Set<ModelFeature> features) {
    public ModelCapabilityRule {
        if (provider == null || provider.isBlank() || model == null || model.isBlank() || features == null)
            throw new IllegalArgumentException("能力规则必须指定供应商、模型和能力集合");
        provider = provider.strip().toLowerCase(Locale.ROOT);
        model = model.strip();
        features = Set.copyOf(features);
        if (features.contains(ModelFeature.STREAM_TOOL_CALL)
                && !features.containsAll(Set.of(ModelFeature.STREAM, ModelFeature.TOOL_CALL)))
            throw new IllegalArgumentException("流式工具调用需要同时声明流式输出和工具调用：" + model);
    }
}
