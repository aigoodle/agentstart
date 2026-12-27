package io.aigoodle.completion.dto.openai;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** An application key exposes a single model, independent of its underlying provider. */
public record OpenAIModelList(String object, List<Model> data) {
    public record Model(String id, String object, long created, @JsonProperty("owned_by") String ownedBy) {}
}
