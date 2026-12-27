package io.aigoodle.knowledge.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.knowledge.KnowledgeTestApplication;
import io.aigoodle.knowledge.index.JdbcVectorStoreFactory;
import io.aigoodle.knowledge.index.VectorStoreFactory;
import io.aigoodle.knowledge.index.VectorStoreManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class VectorStoreSelectionTest {
    private static final String SETTING = "spring-agent.knowledge.vector-store=";
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(KnowledgeTestApplication.class);

    @ParameterizedTest
    @ValueSource(strings = {"pgvector", "elasticsearch", "milvus", "milvuss"})
    void unavailableStoreFailsInsteadOfLosingVectorsOnRestart(String store) {
        runner.withPropertyValues(SETTING + store).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining(SETTING + store)
                    .hasStackTraceContaining("VectorStoreFactory");
        });
    }

    @Test
    void memoryIsAvailableExplicitlyAndByDefault() {
        for (var settings : new ApplicationContextRunner[] {runner, runner.withPropertyValues(SETTING + "memory")}) {
            settings.run(context -> assertThat(context)
                    .hasNotFailed()
                    .hasSingleBean(VectorStoreManager.class)
                    .doesNotHaveBean(VectorStoreFactory.class));
        }
    }

    @Test
    void jdbcUsesTheRelationalStore() {
        runner.withPropertyValues(SETTING + "jdbc")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(JdbcVectorStoreFactory.class));
    }

    @Test
    void hostCanProvideItsOwnStore() {
        VectorStoreFactory host = (dataset, embeddings) -> {
            throw new AssertionError("The store should only be opened on demand");
        };
        runner.withPropertyValues(SETTING + "custom")
                .withBean(VectorStoreFactory.class, () -> host)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(VectorStoreManager.class);
                    assertThat(context.getBean(VectorStoreFactory.class)).isSameAs(host);
                });
    }
}
