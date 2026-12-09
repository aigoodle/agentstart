package io.aigoodle.knowledge.milvus;

import io.agentscope.core.rag.store.MilvusStore;
import io.aigoodle.knowledge.config.GoodleKnowledgeAutoConfiguration;
import io.aigoodle.knowledge.index.VectorStoreFactory;
import io.milvus.client.MilvusServiceClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers a Milvus-backed {@link VectorStoreFactory} when
 * {@code spring-agent.knowledge.vector-store=milvus}. Builds a
 * {@link MilvusServiceClient} from properties unless the app provides its own bean.
 */
@AutoConfiguration(before = GoodleKnowledgeAutoConfiguration.class)
@ConditionalOnClass(MilvusStore.class)
@ConditionalOnProperty(prefix = "spring-agent.knowledge", name = "vector-store", havingValue = "milvus")
@EnableConfigurationProperties(MilvusStoreProperties.class)
public class GoodleMilvusStoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(VectorStoreFactory.class)
    public VectorStoreFactory milvusVectorStoreFactory(MilvusStoreProperties properties) {
        return new MilvusVectorStoreFactory(properties);
    }
}
