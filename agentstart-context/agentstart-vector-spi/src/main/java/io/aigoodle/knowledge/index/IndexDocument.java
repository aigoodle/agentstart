package io.aigoodle.knowledge.index;

import java.util.*;

/** Platform vector document. Stable IDs and payloads do not depend on any indexing SDK. */
public final class IndexDocument {
    private final String vectorId;
    private final String text;
    private final Map<String, Object> payload;
    private Double score;
    private double[] embedding;

    public Map<String, Object> getPayload() {
        return payload;
    }

    public Double getScore() {
        return score;
    }

    public void setScore(Double value) {
        score = value;
    }

    public double[] getEmbedding() {
        return embedding == null ? null : embedding.clone();
    }

    public void setEmbedding(double[] value) {
        embedding = value == null ? null : value.clone();
    }

    private IndexDocument(String id, String text, Map<String, Object> metadata, Double score) {
        this.text = text == null ? "" : text;
        this.payload = Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        vectorId = id;
        setScore(score);
    }

    public String getId() {
        return vectorId;
    }

    public String getText() {
        return text;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        // 显式传入的分段 ID 保持不变。独立创建的文档无需依赖 ORM 生成标识。
        private String id = UUID.randomUUID().toString();
        private String text = "";
        private Map<String, Object> metadata = Map.of();
        private Double score;

        public Builder id(String value) {
            id = value;
            return this;
        }

        public Builder text(String value) {
            text = value;
            return this;
        }

        public Builder metadata(Map<String, Object> value) {
            metadata = value == null ? Map.of() : value;
            return this;
        }

        public Builder score(Double value) {
            score = value;
            return this;
        }

        public IndexDocument build() {
            var payload = new LinkedHashMap<>(metadata);
            payload.put("vectorId", id);
            return new IndexDocument(id, text, payload, score);
        }
    }
}
