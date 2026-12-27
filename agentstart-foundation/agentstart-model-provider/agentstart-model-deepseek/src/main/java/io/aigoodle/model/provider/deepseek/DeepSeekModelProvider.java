package io.aigoodle.model.provider.deepseek;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.provider.builtin.OpenAiCompatibleModelProvider;
import java.util.Set;

/** 兼容独立 starter，目录和传输逻辑复用共享实现。 */
public class DeepSeekModelProvider extends OpenAiCompatibleModelProvider {
    public static final String NAME = "deepseek";
    public static final String DEFAULT_BASE_URL = "https://api.deepseek.com";

    public DeepSeekModelProvider() {
        super(
                NAME,
                "DeepSeek",
                DEFAULT_BASE_URL,
                BuiltinModelProviders.deepseek().predefinedModels(),
                true,
                Set.of(ModelType.LLM),
                null);
    }
}
