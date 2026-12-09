package io.aigoodle.knowledge.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.enums.RetrievalMethod;
import io.aigoodle.knowledge.mapper.DatasetMapper;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.rag.api.RagPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetrievalConfigCompatibilityTest {
    @Test
    void readsTheReportedLegacyDatasetWithoutChangingItsStoredJson() {
        String json =
                """
                {"method":"HYBRID","topK":5,"scoreThreshold":0.0,"vectorWeight":0.7,
                 "rerankModelId":null,"rerankEnabled":false,"rerankerName":"weighted","rerankPoolSize":20}
                """;
        DatasetEntity dataset = new DatasetEntity();
        dataset.setRetrievalConfigJson(json);
        RetrievalConfig config = new DatasetService(mock(DatasetMapper.class)).retrievalConfig(dataset);
        assertThat(config.getMethod()).isEqualTo(RetrievalMethod.VECTOR);
        assertThat(config.getTopK()).isEqualTo(5);
        assertThat(config.getRerankPoolSize()).isEqualTo(20);
        assertThat(config.getRerankerName()).isEqualTo("weighted");
        assertThat(dataset.getRetrievalConfigJson()).isEqualTo(json);
    }

    @Test
    void preservesExplicitRagChannelsAndSettingsInLegacyStoredConfiguration() {
        RetrievalConfig saved = new RetrievalConfig();
        RagPolicy defaults = RagPolicy.defaults();
        RagPolicy policy = new RagPolicy(
                defaults.queryPlanning(),
                new RagPolicy.Retrieval(List.of(RagPolicy.Channel.SPARSE), 42, 2, java.util.Map.of()),
                defaults.fusion(),
                defaults.rerank(),
                defaults.context(),
                defaults.budget());
        saved.setRagPolicy(policy);
        saved.setScoreThreshold(.65);
        saved.setNeighborWindow(2);
        String legacyJson = JsonUtils.toJson(saved).replace("\"VECTOR\"", "\"FULL_TEXT\"");
        RetrievalConfig loaded = RetrievalConfig.fromStoredJson(legacyJson);
        assertThat(loaded.getMethod()).isEqualTo(RetrievalMethod.VECTOR);
        assertThat(loaded.getRagPolicy()).isEqualTo(policy);
        assertThat(loaded.getScoreThreshold()).isEqualTo(.65);
        assertThat(loaded.getNeighborWindow()).isEqualTo(2);
    }

    @Test
    void defaultsMissingSettingsButDoesNotHideInvalidConfiguration() {
        for (String json : new String[] {null, "", "null", "{}"}) {
            assertThat(RetrievalConfig.fromStoredJson(json).getMethod()).isEqualTo(RetrievalMethod.VECTOR);
        }
        assertThatThrownBy(() -> RetrievalConfig.fromStoredJson("{\"method\":\"INVALID\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RetrievalConfig.fromStoredJson("{broken"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
