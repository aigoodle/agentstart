package io.aigoodle.runtime.agentscope;

import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.runtime.ModelInstance;
import java.util.List;

final class NativeTestModels {
    static TextBlock text(String value) {
        return TextBlock.builder().text(value).build();
    }

    static ToolUseBlock tool(String id, String name, String input) {
        return ToolUseBlock.builder()
                .id(id)
                .name(name)
                .input(JsonUtils.parseMap(input))
                .build();
    }

    static ChatResponse response(ContentBlock block) {
        return ChatResponse.builder().content(List.of(block)).build();
    }

    static ModelInstance instance(String id, ModelEndpoint endpoint, Model model) {
        return ModelInstance.forChat(
                id, endpoint, io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.chat(model), null);
    }
}
