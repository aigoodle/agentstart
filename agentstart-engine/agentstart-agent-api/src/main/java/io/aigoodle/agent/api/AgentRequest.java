package io.aigoodle.agent.api;

import java.util.HashMap;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Input to an agent run.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AgentRequest {

    private String query;

    /** Conversation ID for memory; a new one is generated when absent or blank. */
    private String conversationId;

    /** Maximum wall-clock duration of this execution segment; null or non-positive means unlimited. */
    private Long timeoutMillis;

    /** Extra variables available to the agent's instructions template. */
    @Builder.Default
    private Map<String, Object> variables = new HashMap<>();

    /** Trusted in-process hook. Never accepted from a request body or serialized into a checkpoint. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private java.util.function.Consumer<String> onRunStarted;

    /** Kept separate from template variables so form data cannot supply runtime overrides. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private ChatOverrides chatOverrides;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @lombok.ToString.Exclude
    private ChatArtifactTurn chatArtifactTurn;

    public boolean hasChatHistory() {
        return chatOverrides != null && !chatOverrides.history().isEmpty();
    }

    /** A published target can have a stricter contract than the calling workflow node. */
    public AgentRequest forOutputContract(AgentDefinition definition) {
        if (chatArtifactTurn == null || (definition.getOutputSchema() == null
                && !"PLUGIN".equalsIgnoreCase(definition.getRuntimeType()))) return this;
        chatArtifactTurn.disableProjection();
        return toBuilder().chatArtifactTurn(null).build();
    }

    public String answerForMemory(String rawAnswer) {
        return chatArtifactTurn == null || rawAnswer == null || rawAnswer.isBlank()
                ? rawAnswer : chatArtifactTurn.project(rawAnswer);
    }

    public AgentRequest(String query, String conversationId, Long timeoutMillis, Map<String, Object> variables,
            java.util.function.Consumer<String> onRunStarted, ChatOverrides chatOverrides) {
        this(query, conversationId, timeoutMillis, variables, onRunStarted, chatOverrides, null);
    }

    public AgentRequest(String query, String conversationId, Long timeoutMillis, Map<String, Object> variables,
            java.util.function.Consumer<String> onRunStarted) {
        this(query, conversationId, timeoutMillis, variables, onRunStarted, null);
    }

    public AgentRequest(String query, String conversationId, Long timeoutMillis, Map<String, Object> variables) {
        this(query, conversationId, timeoutMillis, variables, null);
    }

    public static AgentRequest of(String query) {
        return AgentRequest.builder().query(query).build();
    }
}
