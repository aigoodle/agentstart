package io.aigoodle.agent.strategy;

import static io.aigoodle.model.runtime.ModelClient.message;

import io.aigoodle.agent.api.AgentMessage;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.agent.api.AgentStrategyType;
import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plan-and-execute strategy: the model first decomposes the task into a list of steps,
 * each step is then executed (optionally invoking a tool), and finally the model
 * synthesises an answer from the step results. Better than ReAct for multi-step tasks
 * where an explicit plan helps.
 */
public class PlanExecuteStrategy implements AgentStrategy {

    private final PlanParser planParser = new PlanParser();
    private final PlannedStepExecutor stepExecutor = new PlannedStepExecutor();

    @Override
    public AgentStrategyType type() {
        return AgentStrategyType.PLAN_EXECUTE;
    }

    @Override
    public AgentResponse run(AgentRunContext context) {
        context.checkActive();
        Map<String, ToolDefinition> tools = new LinkedHashMap<>();
        context.getTools().forEach(tool -> tools.put(tool.name(), tool));
        ModelClient chatClient = context.getChatClient();
        io.aigoodle.ai.chat.ChatOptions chatOptions = AgentChatOptionsFactory.build(context.getDefinition());
        ChatMessage systemMessage = PlanExecutePrompts.system(context, tools.values());
        AgentResponse response = AgentResponse.forConversation(context.getConversationId());

        String planOutput = call(
                context,
                chatClient,
                systemMessage,
                context.getHistory(),
                PlanExecutePrompts.planning(context.getQuery()),
                chatOptions);
        context.checkActive();
        List<String> plannedSteps = planParser.parse(planOutput, context.getQuery());
        recordPlan(response, context, plannedSteps);

        StringBuilder scratchpad = new StringBuilder();
        for (int index = 0; index < plannedSteps.size(); index++) {
            context.checkActive();
            String plannedStep = plannedSteps.get(index);
            String stepOutput = call(
                    context,
                    chatClient,
                    systemMessage,
                    List.of(),
                    PlanExecutePrompts.executeStep(plannedStep),
                    chatOptions);
            String stepResult = stepExecutor.execute(stepOutput, tools, response, context);
            scratchpad
                    .append("Step ")
                    .append(index + 1)
                    .append(": ")
                    .append(plannedStep)
                    .append(" => ")
                    .append(stepResult)
                    .append('\n');
        }

        String finalAnswer = call(
                context,
                chatClient,
                systemMessage,
                List.of(),
                PlanExecutePrompts.synthesize(context.getQuery(), scratchpad),
                chatOptions);
        context.checkActive();
        AgentStep finalStep = AgentStep.of(AgentStep.Kind.FINAL, finalAnswer);
        response.addStep(finalStep);
        context.publishStep(finalStep);
        response.complete(finalAnswer);
        return response;
    }

    private static void recordPlan(AgentResponse response, AgentRunContext context, List<String> plannedSteps) {
        AgentStep planStep = AgentStep.of(AgentStep.Kind.THOUGHT, "Plan: " + plannedSteps);
        response.addStep(planStep);
        context.publishStep(planStep);
    }

    private static String call(
            AgentRunContext context,
            ModelClient client,
            ChatMessage system,
            List<AgentMessage> history,
            String userText,
            io.aigoodle.ai.chat.ChatOptions perApp) {
        context.claimModelCall();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(system);
        for (AgentMessage h : history) {
            messages.add(
                    switch (h.role()) {
                        case ASSISTANT -> message(
                                MessageRole.ASSISTANT, io.aigoodle.common.util.ArtifactMessages.modelText(h.content()));
                        case SYSTEM -> message(MessageRole.SYSTEM, h.content());
                        default -> message(MessageRole.USER, h.content());
                    });
        }
        if (context.getFileContext() != null) messages.add(context.getFileContext());
        messages.add(message(MessageRole.USER, userText));
        var spec = client.prompt().messages(messages);
        if (perApp != null) {
            spec = spec.options(perApp);
        }
        String content = spec.call().content();
        return content == null ? "" : content;
    }
}
