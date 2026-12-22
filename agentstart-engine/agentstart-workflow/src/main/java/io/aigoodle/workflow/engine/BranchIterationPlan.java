package io.aigoodle.workflow.engine;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Execution-only scopes derived from normal IF/ELSE connections; the designer stores no child graph. */
final class BranchIterationPlan {
    final String routerId;
    final Set<String> descendants;
    final Set<String> dependencies;
    final WorkflowGraph body;

    private BranchIterationPlan(WorkflowGraph graph, NodeDef router) {
        routerId = router.getId();
        descendants = new HashSet<>();
        var queue = new ArrayDeque<String>();
        graph.outgoing(routerId).forEach(edge -> queue.add(edge.getTarget()));
        while (!queue.isEmpty()) {
            String id = queue.removeFirst();
            if (!descendants.add(id)) continue;
            graph.outgoing(id).forEach(edge -> queue.add(edge.getTarget()));
        }
        dependencies = new HashSet<>();
        for (EdgeDef edge : graph.getEdges()) {
            if (descendants.contains(edge.getTarget())
                    && !descendants.contains(edge.getSource())
                    && !routerId.equals(edge.getSource())) dependencies.add(edge.getSource());
        }
        body = new WorkflowGraph();
        String entry = routerId + "__item_start";
        Set<String> ids = new HashSet<>();
        graph.getNodes().forEach(node -> ids.add(node.getId()));
        while (ids.contains(entry)) entry += "_";
        body.addNode(NodeDef.of(entry, NodeType.START));
        for (NodeDef node : graph.getNodes()) {
            if (!routerId.equals(node.getId()) && !descendants.contains(node.getId())) continue;
            NodeDef copy = JsonUtils.parse(JsonUtils.toJson(node), NodeDef.class);
            if (routerId.equals(copy.getId())) {
                copy.with("iterationEnabled", false).with("iterationItemActive", true);
            }
            body.addNode(copy);
        }
        body.addEdge(EdgeDef.of(entry, routerId));
        graph.getEdges().stream()
                .filter(edge -> (routerId.equals(edge.getSource()) || descendants.contains(edge.getSource()))
                        && descendants.contains(edge.getTarget()))
                .forEach(body::addEdge);
    }

    static Map<String, BranchIterationPlan> build(WorkflowGraph graph) {
        Map<String, BranchIterationPlan> plans = new LinkedHashMap<>();
        for (NodeDef node : graph.getNodes()) {
            if (node.getType() == NodeType.IF_ELSE
                    && Boolean.parseBoolean(node.getString("iterationEnabled", "false"))) {
                plans.put(node.getId(), new BranchIterationPlan(graph, node));
            }
        }
        for (var left : plans.values()) {
            for (var right : plans.values()) {
                if (left == right
                        || left.descendants.contains(right.routerId)
                        || right.descendants.contains(left.routerId)) continue;
                if (left.descendants.stream().anyMatch(right.descendants::contains)) {
                    throw new IllegalArgumentException(
                            "Independent array IF/ELSE branches cannot share downstream nodes");
                }
            }
            for (NodeDef node : left.body.getNodes()) {
                if (Set.of(
                                        NodeType.ORG_TASK,
                                        NodeType.WAIT_EVENT,
                                        NodeType.SLEEP_UNTIL,
                                        NodeType.APPROVAL,
                                        NodeType.HUMAN_INPUT,
                                        NodeType.VIDEO_GENERATION)
                                .contains(node.getType())
                        || (node.getType() == NodeType.CONNECTOR
                                && "media.video".equals(node.getString("connectorId")))) {
                    throw new IllegalArgumentException(
                            "Array IF/ELSE branches do not support asynchronous waiting nodes");
                }
            }
        }
        return plans;
    }
}
