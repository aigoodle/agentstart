package io.aigoodle.rag.spi;

import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RetrievalCandidate;
import java.util.List;

public interface RagReranker {
    String getName();

    /** Model-backed adapters may require the tenant explicitly bound to the retrieval request. */
    default List<RetrievalCandidate> rerankForRequest(
            RagRequest request, List<RetrievalCandidate> candidates, RagPolicy.Rerank policy) {
        return rerank(request.query(), candidates, policy);
    }

    List<RetrievalCandidate> rerank(String query, List<RetrievalCandidate> candidates, RagPolicy.Rerank policy);
}
