package io.aigoodle.workflow.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class ServerCodeNodeTest {
    @Test
    void missingRuntimeDependencyIdentifiesTheRequiredLibrary() throws Exception {
        try (var loader = new FilteredClassLoader("org.apache.commons.jexl3");
                var context = new AnnotationConfigApplicationContext()) {
            context.setClassLoader(loader);
            context.register(GoodleWorkflowAutoConfiguration.CodeNodeConfiguration.class, NodeExecutorRegistry.class);
            context.refresh();
            var registry = context.getBean(NodeExecutorRegistry.class);
            assertFalse(registry.has(NodeType.CODE));
            var failure = assertThrows(PlatformException.class, () -> registry.get(NodeType.CODE));
            assertEquals("no_executor", failure.getCode());
            assertTrue(failure.getMessage().contains("commons-jexl3"));
        }
    }

    @Test
    void standaloneServerRegistersAndExecutesCodeNodes() {
        // Evaluate the real JEXL classpath condition in the server module, without database or model services.
        try (var context = new AnnotationConfigApplicationContext(
                GoodleWorkflowAutoConfiguration.CodeNodeConfiguration.class, NodeExecutorRegistry.class)) {
            var executor = context.getBean(NodeExecutorRegistry.class).get(NodeType.CODE);
            var node = NodeDef.of("duration", NodeType.CODE).with("code", "inputs.seconds * 1000");
            var result = executor.execute(node, ExecutionContext.start(Map.of("seconds", 5), null, null));

            assertFalse(result.isFailed(), result.getError());
            assertEquals(5000, result.getOutputs().get("result"));
        }
    }
}
