package io.aigoodle.model.runtime;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.model.provider.ModelEndpoint;

/**
 * 模型治理扩展。普通调用与 Agent 共享这条链，按 Spring 顺序装配一次。
 * 限流、脱敏、鉴权等业务策略应直接实现本接口。
 */
@FunctionalInterface
public interface ChatModelDecorator {
    /**
     * 只包装直接调用的外层计量。Agent 自行统计每次推理尝试和预算，不能再套一层同类计量。
     * 该标记仅供调用观测使用，不能承载访问控制。
     */
    @FunctionalInterface
    interface DirectObservation extends ChatModelDecorator {}

    ChatModel decorate(ChatModel delegate, ModelEndpoint endpoint);
}
