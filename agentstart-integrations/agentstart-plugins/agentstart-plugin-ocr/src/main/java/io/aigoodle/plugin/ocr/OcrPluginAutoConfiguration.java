package io.aigoodle.plugin.ocr;

import io.aigoodle.artifact.ArtifactService;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class OcrPluginAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public OcrConfigurationPolicy ocrConfigurationPolicy(
            @Value("${spring-agent.plugin.ocr.allowed-endpoints:http://127.0.0.1:8866/ocr}") String endpoints) {
        return new OcrConfigurationPolicy(endpoints);
    }

    @Bean
    @ConditionalOnMissingBean
    public OcrPlugin ocrPlugin(OcrConfigurationPolicy policy, ObjectProvider<ArtifactService> artifacts)
            throws IOException {
        return new OcrPlugin(policy, artifacts.getIfAvailable());
    }
}
