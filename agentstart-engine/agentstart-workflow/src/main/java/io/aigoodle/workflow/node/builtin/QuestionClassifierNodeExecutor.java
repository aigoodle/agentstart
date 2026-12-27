package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.ChatOptions;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.ArrayList;

/**
 * Classifies the input into one of several classes using an LLM, then branches on the
 * chosen class id (the outgoing handle = class id). Config:
 * {@code modelProvider} + {@code modelName}, {@code classes}
 * (list of {@code {id,name}}), {@code query} (template).
 */
public class QuestionClassifierNodeExecutor implements NodeExecutor {

    private final ModelService modelService;
    private final ClassifierPromptBuilder promptBuilder;
    private final MemoryManager memoryManager;

    public QuestionClassifierNodeExecutor(ModelService modelService) {
        this(modelService, null, null);
    }

    public QuestionClassifierNodeExecutor(ModelService modelService, PromptTemplateService promptTemplateService) {
        this(modelService, promptTemplateService, null);
    }

    public QuestionClassifierNodeExecutor(
            ModelService modelService, PromptTemplateService promptTemplateService, MemoryManager memoryManager) {
        this.modelService = modelService;
        this.promptBuilder = new ClassifierPromptBuilder(promptTemplateService);
        this.memoryManager = memoryManager;
    }

    @Override
    public NodeType type() {
        return NodeType.QUESTION_CLASSIFIER;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        ModelClient chatClient;
        try {
            chatClient = NodeModelResolver.resolve(node, context, modelService);
        } catch (IllegalArgumentException exception) {
            return NodeResult.failure("Question classifier requires modelProvider + modelName");
        }
        ClassifierCategorySet categorySet = ClassifierCategorySet.from(node.getMapList("classes"));
        if (categorySet.isEmpty()) {
            return NodeResult.failure("Question classifier requires 'classes'");
        }
        String query = VariableResolver.render(node.getString("query", "{{#sys.query#}}"), context.getPool());

        var messages = new ArrayList<ChatMessage>();
        messages.add(ModelClient.message(
                MessageRole.SYSTEM, context.withResourceTenant(() -> promptBuilder.build(node, categorySet))));
        messages.addAll(WorkflowMemoryMessages.load(memoryManager, node, context));
        messages.add(ModelClient.message(MessageRole.USER, query));
        ModelClient.Request request = chatClient.prompt().messages(messages);
        ChatOptions nodeOptions = NodeModelResolver.perNodeOptions(node);
        if (nodeOptions != null) {
            request = request.options(nodeOptions);
        }
        var completion = request.call();
        ClassifierCategorySet.ClassifierCategory selectedCategory = categorySet.match(completion.content());
        var result = NodeResult.empty()
                .output("classId", selectedCategory.id())
                .output("className", selectedCategory.name())
                .handle(selectedCategory.id());
        LlmNodeExecutor.attachUsage(node, completion.chatResponse(), result);
        return result;
    }
}
