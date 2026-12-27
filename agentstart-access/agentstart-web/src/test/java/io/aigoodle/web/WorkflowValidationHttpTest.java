package io.aigoodle.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.web.common.GlobalExceptionHandler;
import io.aigoodle.web.controller.WorkflowValidationController;
import io.aigoodle.workflow.engine.WorkflowCompiler;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.mapper.WorkflowMapper;
import io.aigoodle.workflow.mapper.WorkflowRunMapper;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** HTTP contract with the real runtime codec/compiler and no persistence or execution. */
class WorkflowValidationHttpTest {
    private final WorkflowMapper definitions = mock(WorkflowMapper.class);
    private final WorkflowRunMapper runs = mock(WorkflowRunMapper.class);
    private final WorkflowEngine engine = mock(WorkflowEngine.class);
    private final WorkflowService workflows = new WorkflowService(definitions, runs, engine);
    private final MockMvc http = MockMvcBuilders.standaloneSetup(
                    new WorkflowValidationController(workflows, new WorkflowCompiler()))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(JsonUtils.mapper()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void validatesWithoutExecutingHttpNodesAndAcceptsDesignerAliases() {
        Map<String, Object> graph = Map.of(
                "nodes",
                        List.of(
                                Map.of("id", "start", "type", "START"),
                                Map.of(
                                        "id",
                                        "call",
                                        "type",
                                        "HTTP",
                                        "data",
                                        Map.of("url", "http://127.0.0.1:1/never-call")),
                                Map.of(
                                        "id",
                                        "end",
                                        "type",
                                        "END",
                                        "data",
                                        Map.of("outputs", Map.of("body", "{{#call.body#}}")))),
                "edges",
                        List.of(
                                Map.of("source", "start", "target", "call"),
                                Map.of("source", "call", "target", "end")));
        JsonNode body = validate(graph);
        assertThat(body.path("code").asText()).isEqualTo("ok");
        assertThat(body.path("data").path("valid").asBoolean()).isTrue();
        assertThat(body.path("data").path("nodeCount").asInt()).isEqualTo(3);
    }

    @Test
    void rejectsMissingGraphAndInvalidReferencesWithoutSaving() {
        assertThat(validate(null).path("code").asText()).isEqualTo("graph_required");
        Map<String, Object> graph = Map.of(
                "nodes",
                        List.of(
                                Map.of("id", "start", "type", "START"),
                                Map.of(
                                        "id",
                                        "end",
                                        "type",
                                        "END",
                                        "data",
                                        Map.of("outputs", Map.of("x", "{{#missing.text#}}")))),
                "edges", List.of(Map.of("source", "start", "target", "end")));
        JsonNode body = validate(graph);
        assertThat(body.path("code").asText()).isNotEqualTo("ok");
        assertThat(body.path("message").asText()).contains("missing");
    }

    @Test
    void rejectsCyclesAndMissingBranchHandles() {
        Map<String, Object> nodes = Map.of(
                "nodes",
                        List.of(
                                Map.of("id", "start", "type", "START"),
                                Map.of("id", "branch", "type", "IF_ELSE"),
                                Map.of("id", "end", "type", "END")),
                "edges",
                        List.of(
                                Map.of("source", "start", "target", "branch"),
                                Map.of("source", "branch", "target", "end")));
        assertThat(validate(nodes).path("code").asText()).isNotEqualTo("ok");
        assertThat(validate(Map.of(
                                "nodes",
                                        List.of(
                                                Map.of("id", "start", "type", "START"),
                                                Map.of("id", "end", "type", "END")),
                                "edges",
                                        List.of(
                                                Map.of("source", "start", "target", "end"),
                                                Map.of("source", "end", "target", "start"))))
                        .path("code")
                        .asText())
                .isNotEqualTo("ok");
    }

    private JsonNode validate(Object graph) {
        try {
            String body = http.perform(post("/workflows/validate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(JsonUtils.toJson(graph == null ? Map.of() : Map.of("graph", graph))))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            verifyNoInteractions(definitions, runs, engine);
            return JsonUtils.mapper().readTree(body);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}
