package io.aigoodle.knowledge.index.agentscope;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.rag.model.*;
import io.aigoodle.knowledge.index.IndexDocument;

/** Stable platform identifiers are retained in the SDK's physical document keys. */
public final class AgentScopeDocuments {
    private AgentScopeDocuments() {}

    public static Document toSdk(IndexDocument value) {
        var document =
                new Document(DocumentMetadata.builder()
                        .docId(value.getId())
                        .chunkId(String.valueOf(value.getPayload().getOrDefault("segmentId", value.getId())))
                        .payload(value.getPayload())
                        .content(TextBlock.builder().text(value.getText()).build())
                        .build()) {
                    public String getId() {
                        return value.getId();
                    }
                };
        document.setScore(value.getScore());
        document.setEmbedding(value.getEmbedding());
        return document;
    }

    public static IndexDocument fromSdk(Document document) {
        var value = IndexDocument.builder()
                .id(String.valueOf(document.getPayload().getOrDefault("vectorId", document.getId())))
                .text(document.getMetadata().getContentText())
                .metadata(document.getPayload())
                .score(document.getScore())
                .build();
        value.setEmbedding(document.getEmbedding());
        return value;
    }
}
