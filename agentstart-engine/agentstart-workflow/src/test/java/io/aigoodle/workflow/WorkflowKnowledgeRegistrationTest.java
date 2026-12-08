package io.aigoodle.workflow;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.builtin.DocumentExtractorNodeExecutor;
import io.aigoodle.workflow.node.builtin.KnowledgeRetrievalNodeExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = WorkflowTestApplication.class)
class WorkflowKnowledgeRegistrationTest {

    @Autowired
    private NodeExecutorRegistry registry;

    @Test
    void registersKnowledgeRetrievalExecutor() {
        assertInstanceOf(KnowledgeRetrievalNodeExecutor.class, registry.get(NodeType.KNOWLEDGE_RETRIEVAL));
    }

    @Test
    void registersDocumentExtractorExecutor() {
        assertInstanceOf(DocumentExtractorNodeExecutor.class, registry.get(NodeType.DOCUMENT_EXTRACTOR));
    }
}
