package io.aigoodle.knowledge.index;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;
import io.aigoodle.model.service.ModelService;
import java.util.*;
import org.junit.jupiter.api.Test;

class NativeIndexLifecycleTest {
    @Test
    void credentialsEvictionRebuildsTheIndexHandleAndClosesThePreviousBackend() {
        var models = mock(ModelService.class);
        var firstEmbedding = mock(EmbeddingModel.class);
        var secondEmbedding = mock(EmbeddingModel.class);
        when(models.getEmbeddingModel("t", "m")).thenReturn(firstEmbedding, secondEmbedding);
        var first = mock(AgentScopeVectorIndex.class);
        var second = mock(AgentScopeVectorIndex.class);
        var factory = mock(VectorStoreFactory.class);
        var dataset = new DatasetEntity();
        dataset.setTenantId("t");
        dataset.setId("d");
        dataset.setEmbeddingModelId("m");
        when(factory.create(dataset, firstEmbedding)).thenReturn(first);
        when(factory.create(dataset, secondEmbedding)).thenReturn(second);
        var manager = new VectorStoreManager(models, factory);
        assertSame(first, manager.getStore(dataset));
        assertSame(second, manager.getStore(dataset));
        verify(first).close();
        verify(second, never()).close();
        manager.close();
        verify(second).close();
    }

    @Test
    void legacyExternalIndexRequiresRebuildButCompatibleJdbcDataDoesNot() {
        var dataset = new DatasetEntity();
        dataset.setTenantId("t");
        dataset.setId("d");
        dataset.setVectorEngine("SPRING_AI");
        VectorStoreFactory external = (d, e) -> null;
        var externalManager = new VectorStoreManager(mock(ModelService.class), external);
        assertThrows(
                io.aigoodle.common.exception.PlatformException.class, () -> externalManager.requireSearchable(dataset));
        var jdbcFactory = new JdbcVectorStoreFactory(mock(org.springframework.jdbc.core.JdbcTemplate.class), null);
        assertDoesNotThrow(
                () -> new VectorStoreManager(mock(ModelService.class), jdbcFactory).requireSearchable(dataset));
    }

    @Test
    void physicalNamespaceIncludesTenantAndDoesNotCollapseSanitizedDatasetIds() {
        var a = new DatasetEntity();
        a.setTenantId("a");
        a.setId("a-b");
        var b = new DatasetEntity();
        b.setTenantId("a");
        b.setId("a_b");
        var c = new DatasetEntity();
        c.setTenantId("b");
        c.setId("a-b");
        assertEquals(
                3,
                Set.of(VectorNamespace.suffix(a), VectorNamespace.suffix(b), VectorNamespace.suffix(c))
                        .size());
    }
}
