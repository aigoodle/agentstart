package io.aigoodle.model.provider.azure;

import io.aigoodle.model.provider.ModelProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class AzureSpeechAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "azureSpeechModelProvider")
    public ModelProvider azureSpeechModelProvider() {
        return new AzureSpeechModelProvider();
    }
}
