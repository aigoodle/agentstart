package io.aigoodle.workflow.invocation;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.memory.ConversationImages;
import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.video.VideoModel;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.invocation.InvocationContract.Candidate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;

/** One authorized definition and its effective catalog, scoped to a single read or start. */
public final class InvocationRuntime {
    public record Bound(WorkflowGraph graph, Map<String, Object> inputs) {}

    private final WorkflowGraph graph;
    private final String version;
    private final InvocationContract contract;
    private final BiPredicate<Candidate, VideoChecks> available;

    private record VideoRule(String selector, String option, String field, Map<?, ?> schema) {}
    private record VideoChecks(String entry, List<VideoRule> rules) {
        boolean requiresFrame() {
            return "image-to-video".equals(entry);
        }
    }

    public InvocationRuntime(WorkflowGraph graph, String version, String tenant, String resource, ModelService models) {
        this.graph = graph;
        this.version = version;
        this.contract = InvocationContract.from(graph);
        this.available = (candidate, checks) -> {
            if (models == null || resource == null) return false;
            // Media plugins execute under the caller. An owner's model id cannot be delegated across tenants.
            if (!Objects.equals(tenant, resource) && !"LLM".equals(candidate.type())) return false;
            try {
                if (resource.equals(UserContextHolder.currentTenantId()))
                    return supports(models, resource, candidate, checks);
                var reader = CurrentUser.builder().tenantId(resource).userId(UserContextHolder.currentUserId()).build();
                return UserContextHolder.callAs(reader, () -> supports(models, resource, candidate, checks));
            } catch (PlatformException | IllegalArgumentException | UnsupportedOperationException e) {
                return false;
            }
        };
    }

    public void validatePublication() {
        for (var choice : contract.candidates()) {
            if (!available.test(choice, new VideoChecks(null, null)))
                throw new PlatformException("model_unavailable",
                        "参数 " + choice.field() + " 的选项 " + choice.key() + " 未启用或不支持绑定节点，请重新选择", null);
        }
    }

    public Map<String, Object> config(String entry) {
        return contract.config(version, entry, candidate -> available.test(candidate, new VideoChecks(entry, null)));
    }

    public Bound prepare(Map<String, Object> inputs) {
        if (!contract.configured()) {
            if (inputs != null && (inputs.containsKey("configRevision")
                    || inputs.get("data") instanceof Map<?, ?> nested && nested.containsKey("configRevision")))
                throw new PlatformException("config_changed", "应用参数已更新，请刷新后重新提交", null);
            return new Bound(graph, inputs);
        }
        var rules = new ArrayList<VideoRule>();
        var values = contract.normalize(inputs == null ? Map.of() : inputs, version,
                (candidate, entry) -> available.test(candidate, new VideoChecks(entry, rules)));
        if ("image-to-video".equals(values.get("entry")) && ConversationImages.last(values.get("attachments")).isEmpty())
            throw InvocationContract.parameter("attachments", "图生视频需要已上传的首帧图片");
        // A free numeric input may be less restrictive than the provider. Check its actual value
        // before an unrelated upstream node can incur a charge, reusing the schema from the read.
        for (var rule : rules) {
            if (rule.option().equals(values.get(rule.selector())) && values.containsKey(rule.field())
                    && !accepts(rule.schema(), values.get(rule.field())))
                throw InvocationContract.parameter(rule.field(), "超出所选视频模型支持的范围");
        }
        return new Bound(contract.bind(graph, values), values);
    }

    private boolean supports(ModelService models, String tenant, Candidate choice, VideoChecks checks) {
        ModelType type = ModelType.valueOf(choice.type());
        var row = models.previewSelection(tenant, type, choice.ref());
        if (type == ModelType.LLM) {
            Set<ModelFeature> features = models.selectionFeatures(row);
            for (var node : choice.nodes()) {
                if ((node.get("visionArtifactSelector") != null || Boolean.TRUE.equals(node.get("vision")))
                        && !features.contains(ModelFeature.VISION)) return false;
                if (node.getType() == NodeType.AGENT && node.get("tools") instanceof List<?> tools && !tools.isEmpty()
                        && !features.contains(ModelFeature.TOOL_CALL)) return false;
            }
        }
        if (type == ModelType.VIDEO) {
            var video = models.previewVideo(row);
            if (checks.requiresFrame() && !video.operations().contains("IMAGE_TO_VIDEO")) return false;
            for (var node : choice.nodes()) if (!supportsVideo(video, node, choice, checks)) return false;
        }
        return true;
    }

    private boolean supportsVideo(VideoModel video, NodeDef node, Candidate choice, VideoChecks checks) {
        var inputs = node.get("inputs") instanceof Map<?, ?> map ? map : Map.of();
        Object params = node.getType() == NodeType.CONNECTOR ? inputs.get("parameters") : node.get("parameters");
        var options = params instanceof Map<?, ?> map ? map : Map.of();
        boolean frame = !"VARIABLE".equals(node.getString("videoReferenceSource", "VARIABLE"))
                || options.containsKey("img_url") && !Objects.toString(options.get("img_url"), "").isBlank();
        if (!video.operations().contains(frame ? "IMAGE_TO_VIDEO" : "TEXT_TO_VIDEO")) return false;
        if (options.containsKey("nativeSpeech") && !video.digitalHuman().nativeSpeech()) return false;
        if (options.containsKey("narration") && !video.digitalHuman().fixedVoice()) return false;
        if (!(video.parameterSchema().get("properties") instanceof Map<?, ?> properties)) return true;
        // Direct START bindings must support all options advertised to a caller, including numeric enums.
        var start = graph.startNode();
        for (var field : start.getMapList("variables")) {
            if (!(field.get("ui") instanceof Map<?, ?> ui) || !Boolean.TRUE.equals(ui.get("exposed"))) continue;
            String template = "{{#" + start.getId() + "." + field.get("name") + "#}}";
            for (var binding : options.entrySet()) {
                if (!template.equals(binding.getValue()) || !(properties.get(binding.getKey()) instanceof Map<?, ?> rule))
                    continue;
                if (checks.rules() != null)
                    checks.rules().add(new VideoRule(choice.field(), choice.key(), (String) field.get("name"), rule));
                if (field.get("options") instanceof List<?> choices) {
                    for (var item : choices)
                        if (item instanceof Map<?, ?> option && !accepts(rule, option.get("value"))) return false;
                }
                for (var key : List.of("defaultValue", "min", "max"))
                    if (field.get(key) != null && !accepts(rule, field.get(key))) return false;
            }
        }
        return true;
    }

    private static boolean accepts(Map<?, ?> rule, Object value) {
        if (("integer".equals(rule.get("type")) || "number".equals(rule.get("type"))) && !(value instanceof Number)
                || "string".equals(rule.get("type")) && !(value instanceof String)
                || "boolean".equals(rule.get("type")) && !(value instanceof Boolean)) return false;
        if (value instanceof Number n) {
            if ("integer".equals(rule.get("type")) && n.doubleValue() != Math.rint(n.doubleValue())) return false;
            if (rule.get("minimum") instanceof Number min && n.doubleValue() < min.doubleValue()) return false;
            if (rule.get("maximum") instanceof Number max && n.doubleValue() > max.doubleValue()) return false;
        }
        return !(rule.get("enum") instanceof List<?> choices) || choices.stream().anyMatch(item ->
                item instanceof Number n && value instanceof Number v
                        ? n.doubleValue() == v.doubleValue() : Objects.equals(item, value));
    }
}
