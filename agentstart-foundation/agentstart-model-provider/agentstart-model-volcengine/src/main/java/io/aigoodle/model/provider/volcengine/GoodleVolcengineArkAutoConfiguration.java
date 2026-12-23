package io.aigoodle.model.provider.volcengine;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class GoodleVolcengineArkAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "volcengineArkModelProvider")
    public VolcengineArkModelProvider volcengineArkModelProvider() {
        return new VolcengineArkModelProvider();
    }
}
