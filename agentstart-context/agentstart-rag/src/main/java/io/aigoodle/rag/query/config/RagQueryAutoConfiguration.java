package io.aigoodle.rag.query.config;

import io.aigoodle.model.runtime.ModelClientProvider;
import io.aigoodle.rag.query.DirectQueryPlanner;
import io.aigoodle.rag.query.ModelQueryPlanner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(afterName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class RagQueryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(DirectQueryPlanner.class)
    DirectQueryPlanner directQueryPlanner() {
        return new DirectQueryPlanner();
    }

    @Bean
    @ConditionalOnMissingBean(ModelQueryPlanner.class)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnBean(ModelClientProvider.class)
    ModelQueryPlanner modelQueryPlanner(ModelClientProvider clients) {
        return new ModelQueryPlanner(clients);
    }
}
