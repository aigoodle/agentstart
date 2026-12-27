package io.aigoodle.knowledge.milvus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.rag.store.MilvusStore;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.VectorNamespace;
import io.aigoodle.knowledge.index.VectorStoreFactory;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.database.response.ListDatabasesResp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MilvusStoreAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GoodleMilvusStoreAutoConfiguration.class));

    @Test
    void selectedAdapterBindsSettingsWithoutConnectingAtStartup() {
        runner.withPropertyValues(
                        "spring-agent.knowledge.vector-store=milvus",
                        "spring-agent.knowledge.milvus.uri=http://127.0.0.1:1",
                        "spring-agent.knowledge.milvus.database-name=twin",
                        "spring-agent.knowledge.milvus.metric-type=IP",
                        "spring-agent.knowledge.milvus.token=test-token",
                        "spring-agent.knowledge.milvus.collection-prefix=nodes_")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(VectorStoreFactory.class);
                    assertThat(context.getBean(VectorStoreFactory.class)).isInstanceOf(MilvusVectorStoreFactory.class);
                    var factory = (MilvusVectorStoreFactory) context.getBean(VectorStoreFactory.class);
                    var dataset = new DatasetEntity();
                    dataset.setTenantId("t");
                    dataset.setId("d");
                    var embeddings = mock(EmbeddingModel.class);
                    when(embeddings.getDimensions()).thenReturn(128);

                    // Keep the native AgentScope builder and collection schema, mock only the V2 transport.
                    try (var clients = mockConstruction(MilvusClientV2.class, (client, creation) -> {
                        var config = (ConnectConfig) creation.arguments().getFirst();
                        assertThat(config.getUri()).isEqualTo("http://127.0.0.1:1");
                        assertThat(config.getToken()).isEqualTo("test-token");
                        when(client.listDatabases()).thenReturn(ListDatabasesResp.builder()
                                .databaseNames(List.of("twin"))
                                .build());
                    })) {
                        try (var index = factory.create(dataset, embeddings)) {
                            assertThat(index.nativeStore()).isInstanceOf(MilvusStore.class);
                            var client = clients.constructed().getFirst();
                            verify(client).useDatabase("twin");
                            var request = ArgumentCaptor.forClass(CreateCollectionReq.class);
                            verify(client).createCollection(request.capture());
                            var collection = request.getValue();
                            assertThat(collection.getCollectionName()).isEqualTo("nodes_" + VectorNamespace.suffix(dataset));
                            assertThat(collection.getDatabaseName()).isEqualTo("twin");
                            assertThat(collection.getIndexParams().getFirst().getMetricType())
                                    .isEqualTo(IndexParam.MetricType.IP);
                            assertThat(((MilvusStore) index.nativeStore()).getDimensions()).isEqualTo(128);
                        }
                        verify(clients.constructed().getFirst()).close();
                    }
                });
    }

    @Test
    void missingV2ClientDoesNotRegisterAnUnusableFactory() {
        runner.withClassLoader(new FilteredClassLoader(MilvusClientV2.class))
                .withPropertyValues("spring-agent.knowledge.vector-store=milvus")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(VectorStoreFactory.class));
    }

    @Test
    void unselectedAdapterDoesNotReplaceDefaultStore() {
        runner.withPropertyValues("spring-agent.knowledge.vector-store=jdbc")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(VectorStoreFactory.class));
    }

    @Test
    void hostFactoryTakesPrecedence() {
        var host = mock(VectorStoreFactory.class);
        runner.withPropertyValues("spring-agent.knowledge.vector-store=milvus")
                .withBean(VectorStoreFactory.class, () -> host)
                .run(context ->
                        assertThat(context.getBean(VectorStoreFactory.class)).isSameAs(host));
    }
}
