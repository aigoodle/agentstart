package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.chat.ChatOptions;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;

/**
 * Resolves a {@link ModelClient} from an LLM-shaped workflow node.
 *
 * <p>The console saves the picked model as a nested {@code model} object on the
 * node's data — {@code {"modelName": "qwen3.6-plus", "modelProvider": "qwen"}}.
 * Older node configs used a flat top-level {@code modelId} carrying an
 * {@code agent_model.id} UUID; both shapes are still accepted so persisted
 * graphs keep loading.</p>
 */
final class NodeModelResolver {

    private NodeModelResolver() {}

    static ModelClient resolve(NodeDef node, ExecutionContext context, ModelService modelService) {
        String tenantId = tenantOf(context);
        return context.withResourceTenant(
                () -> modelService.getModelClient(tenantId, resolveEntityId(node, context, modelService)));
    }

    /** Returns the native AgentScope model with endpoint instrumentation. */
    static ChatModel resolveModel(NodeDef node, ExecutionContext context, ModelService modelService) {
        String tenantId = tenantOf(context);
        return context.withResourceTenant(
                () -> modelService.getChatModel(tenantId, resolveEntityId(node, context, modelService)));
    }

    /**
     * Walk the node config, find whichever locator the designer wrote, and
     * hydrate the matching {@code agent_model} row (creating one via
     * {@link ModelService#findOrMaterialize} when only the provider+name pair
     * is given). Returns the resolved entity's id so callers can pick between
     * {@link ModelService#getModelClient(String) getModelClient(id)} and
     * {@link ModelService#getChatModel(String) getModel(id)}.
     */
    private static String resolveEntityId(NodeDef node, ExecutionContext context, ModelService modelService) {
        // A wait can outlive a model enable switch. Recheck the pinned selection before each new call.
        if (Boolean.TRUE.equals(node.get("invocationBound")) && node.get("model") instanceof java.util.Map<?, ?> ref) {
            var selected = modelService.previewSelection(tenantOf(context), ModelType.LLM, ref);
            if (selected.getId() != null) return selected.getId();
        }
        NodeModelReference modelReference = NodeModelReference.from(node);
        if (modelReference != null && modelReference.identifiesProviderModel()) {
            ModelEntity entity = modelService.findOrMaterialize(
                    tenantOf(context), modelReference.provider(), modelReference.modelName(), ModelType.LLM);
            return entity.getId();
        }
        if (modelReference != null && modelReference.identifiesEntity()) {
            return modelReference.entityId();
        }
        throw new IllegalArgumentException(
                "Node '" + node.getId() + "' has no resolvable model (need modelProvider + modelName)");
    }

    /** Prefer the run-bound tenant and fall back to the current authenticated user. */
    private static String tenantOf(ExecutionContext context) {
        String tenantId = context == null ? null : context.resourceTenant();
        return tenantId == null || tenantId.isBlank() ? UserContextHolder.currentTenantId() : tenantId;
    }

    /** Convert per-node settings directly into native AgentScope options. */
    static ChatOptions perNodeOptions(NodeDef node) {
        NodeModelReference modelReference = NodeModelReference.from(node);
        if (modelReference == null) return null;
        var settings = modelReference.completionSettings();
        var overrides = node.getChatOverrides();
        if (overrides != null && overrides.hasSettings()) settings = overrides.settings(settings);
        return settings.isEmpty() ? null : ModelOptions.build(modelReference.provider(), settings);
    }
}
