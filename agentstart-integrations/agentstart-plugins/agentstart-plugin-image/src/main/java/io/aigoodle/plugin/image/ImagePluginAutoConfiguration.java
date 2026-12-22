package io.aigoodle.plugin.image;

import io.aigoodle.model.image.ImageModelService;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.*;
import java.io.IOException;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(afterName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class ImagePluginAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ImageModelService imageModelService(
            ModelService models,
            ModelProviderRegistry providers,
            ProviderDefinitionService definitions,
            ProviderModelSettingsService settings,
            org.springframework.beans.factory.ObjectProvider<io.aigoodle.model.runtime.ImageModelDecorator>
                    decorators) {
        var service = new ImageModelService(models, providers, definitions, settings);
        service.setDecorators(decorators.orderedStream().toList());
        return service;
    }

    @Bean
    @ConditionalOnMissingBean
    public ImageGenerationPlugin imageGenerationPlugin(ImageModelService models) throws IOException {
        return new ImageGenerationPlugin(models);
    }
}
