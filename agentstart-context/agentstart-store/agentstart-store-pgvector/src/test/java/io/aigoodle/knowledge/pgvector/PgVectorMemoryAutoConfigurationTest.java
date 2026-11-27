package io.aigoodle.knowledge.pgvector;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.memory.LongTermMemoryIndex;
import io.aigoodle.model.service.ModelService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

class PgVectorMemoryAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PgVectorMemoryAutoConfiguration.class))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(ModelService.class, () -> mock(ModelService.class));

    @Test
    void onlyActivatesForExplicitPersonalMemoryBackend() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(LongTermMemoryIndex.class));
        runner.withPropertyValues("spring-agent.memory.vector-store=pgvector")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(LongTermMemoryIndex.class));
    }

    @Test
    void respectsHostIndexOverride() {
        LongTermMemoryIndex host = mock(LongTermMemoryIndex.class);
        runner.withPropertyValues("spring-agent.memory.vector-store=pgvector")
                .withBean(LongTermMemoryIndex.class, () -> host)
                .run(context ->
                        assertThat(context.getBean(LongTermMemoryIndex.class)).isSameAs(host));
    }

    @Test
    void rejectsInvalidDimensions() {
        runner.withPropertyValues(
                        "spring-agent.memory.vector-store=pgvector", "spring-agent.memory.pgvector.dimensions=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
