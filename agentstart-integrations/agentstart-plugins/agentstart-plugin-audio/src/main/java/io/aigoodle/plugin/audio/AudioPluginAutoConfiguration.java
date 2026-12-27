package io.aigoodle.plugin.audio;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.model.speech.SpeechModelService;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(afterName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class AudioPluginAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AudioPlugin audioPlugin(SpeechModelService models, ObjectProvider<ArtifactService> artifacts)
            throws IOException {
        return new AudioPlugin(models, artifacts.getIfAvailable());
    }
}
