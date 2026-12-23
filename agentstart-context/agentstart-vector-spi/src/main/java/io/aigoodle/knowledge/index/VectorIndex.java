package io.aigoodle.knowledge.index;
/** Platform vector indexing contract; backend SDK types never cross this boundary. */
public interface VectorIndex extends AutoCloseable {
    void add(java.util.List<IndexDocument> documents);

    void delete(java.util.List<String> ids);

    java.util.List<IndexDocument> similaritySearch(VectorSearchRequest request);

    default void close() {}
}
