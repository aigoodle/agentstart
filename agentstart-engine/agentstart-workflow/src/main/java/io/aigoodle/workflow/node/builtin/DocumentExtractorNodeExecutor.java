package io.aigoodle.workflow.node.builtin;

import io.aigoodle.knowledge.reader.DocumentExtractor;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;

/** Extracts text from inline or variable-backed document content. */
public class DocumentExtractorNodeExecutor implements NodeExecutor {

    private final DocumentExtractor documentExtractor;
    private io.aigoodle.artifact.ArtifactService artifacts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setArtifacts(io.aigoodle.artifact.ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    private DocumentExtractionRequest request(NodeDef node, ExecutionContext context) {
        String ref = node.getString("contentRef", "sys.fileContent");
        Object value = context.getPool().get(ref);
        String id = value instanceof java.util.Map<?, ?> file && file.get("artifactId") instanceof String saved
                ? saved
                : value instanceof String url
                        ? artifacts == null
                                ? io.aigoodle.artifact.ArtifactService.referenceId(url)
                                : artifacts.resolveId(context.getTenantId(), context.getUserId(), url)
                        : value instanceof java.util.Map<?, ?> file && file.get("url") instanceof String url
                                ? artifacts == null
                                        ? io.aigoodle.artifact.ArtifactService.referenceId(url)
                                        : artifacts.resolveId(context.getTenantId(), context.getUserId(), url)
                                : null;
        if (id == null) return DocumentExtractionRequest.from(node, context);
        if (artifacts == null)
            throw new IllegalArgumentException("Artifact storage service is required for file extraction");
        var file = artifacts.file(context.getTenantId(), context.getUserId(), id);
        if (file.byteSize() > 32 * 1024 * 1024)
            throw new IllegalArgumentException("Document extraction file exceeds 32 MiB");
        try (var input = artifacts.open(context.getTenantId(), context.getUserId(), id, 0, file.byteSize())) {
            byte[] bytes = input.readNBytes(32 * 1024 * 1024 + 1);
            if (bytes.length != file.byteSize()) throw new IllegalArgumentException("Incomplete artifact content");
            return new DocumentExtractionRequest(bytes, file.filename(), node.getString("readerName"), ref);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Cannot read artifact document", failure);
        }
    }

    public DocumentExtractorNodeExecutor(DocumentExtractor documentExtractor) {
        this.documentExtractor = documentExtractor;
    }

    @Override
    public NodeType type() {
        return NodeType.DOCUMENT_EXTRACTOR;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        DocumentExtractionRequest request = request(node, context);
        if (!request.hasContent()) {
            return NodeResult.failure("Document extractor: no content found at '" + request.contentReference() + "'");
        }

        String extractedText = request.extractWith(documentExtractor);
        return NodeResult.empty()
                .output("text", extractedText)
                .output("filename", request.filename())
                .output("length", extractedText == null ? 0 : extractedText.length());
    }
}
