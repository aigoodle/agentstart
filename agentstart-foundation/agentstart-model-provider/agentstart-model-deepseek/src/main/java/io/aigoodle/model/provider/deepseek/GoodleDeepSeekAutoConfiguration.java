package io.aigoodle.model.provider.deepseek;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Publishes a {@link DeepSeekModelProvider} bean. Runs before the model auto-config
 * so it lands in the {@code ObjectProvider<ModelProvider>} feed and beats the
 * built-in {@code "deepseek"} preset.
 */
@AutoConfiguration(beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class GoodleDeepSeekAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "deepSeekModelProvider")
    public DeepSeekModelProvider deepSeekModelProvider() {
        return new DeepSeekModelProvider();
    }
}
