package io.aigoodle.knowledge.milvus;

import io.agentscope.core.rag.store.MilvusStore;
import io.aigoodle.knowledge.config.GoodleKnowledgeAutoConfiguration;
import io.aigoodle.knowledge.index.VectorStoreFactory;
import io.milvus.v2.client.MilvusClientV2;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers a Milvus-backed {@link VectorStoreFactory} when
 * {@code spring-agent.knowledge.vector-store=milvus}. AgentScope opens a Milvus V2
 * client when a dataset index is first used. A host can supply its own factory.
 */
@AutoConfiguration(before = GoodleKnowledgeAutoConfiguration.class)
@ConditionalOnClass({MilvusStore.class, MilvusClientV2.class})
@ConditionalOnProperty(prefix = "spring-agent.knowledge", name = "vector-store", havingValue = "milvus")
@EnableConfigurationProperties(MilvusStoreProperties.class)
public class GoodleMilvusStoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(VectorStoreFactory.class)
    public VectorStoreFactory milvusVectorStoreFactory(MilvusStoreProperties properties) {
        return new MilvusVectorStoreFactory(properties);
    }
}
