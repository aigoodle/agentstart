package io.aigoodle.completion.dto.openai;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Text message. Clients can send a string or an ordered list of text parts. */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OpenAIMessage {

    private String role;
    private String content;
    private String name;

    @JsonIgnore
    private String unsupportedParameter;

    @JsonCreator
    public OpenAIMessage(
            @JsonProperty("role") String role,
            @JsonProperty("content") Object content,
            @JsonProperty("name") String name) {
        this.role = role;
        this.content = text(content);
        this.name = name;
    }

    private static String text(Object value) {
        if (value == null || value instanceof String) return (String) value;
        if (!(value instanceof List<?> parts)) throw new IllegalArgumentException("Invalid message content");
        var text = new StringBuilder();
        for (Object item : parts) {
            if (!(item instanceof Map<?, ?> part)
                    || !"text".equals(part.get("type"))
                    || !(part.get("text") instanceof String fragment)) {
                throw new IllegalArgumentException("Only text content parts are supported");
            }
            text.append(fragment);
        }
        return text.toString();
    }

    @JsonAnySetter
    public void unsupported(String key, Object value) {
        if (value != null && unsupportedParameter == null) unsupportedParameter = key;
    }

    public static OpenAIMessage assistant(String content) {
        OpenAIMessage m = new OpenAIMessage();
        m.setRole("assistant");
        m.setContent(content);
        return m;
    }

    public static OpenAIMessage user(String content) {
        OpenAIMessage m = new OpenAIMessage();
        m.setRole("user");
        m.setContent(content);
        return m;
    }
}
