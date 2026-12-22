package io.aigoodle.organization;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.builtin.CalculatorTool;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.aigoodle.tool.execution.ToolExecutionPolicy;
import java.util.Map;

/** Only the server can install this guard on a short-lived delegated principal. */
final class OrganizationAgentToolPolicy implements ToolExecutionPolicy {
    static final String KEY = "organization.executionGuard";

    record Guard(String tenant, boolean calculator, Runnable recheck) {}

    @Override
    public Decision evaluate(ToolDefinition tool, Map<String, Object> arguments, ToolExecutionContext context) {
        var principal = UserContextHolder.get();
        if (principal == null || !(principal.attr(KEY) instanceof Guard guard)) return Decision.allow();
        // A dynamic provider can replace registry entries, so checking the name alone is insufficient.
        if (!guard.tenant().equals(context.tenantId())
                || !guard.calculator()
                || tool.getClass() != CalculatorTool.class
                || !(arguments.get("expression") instanceof String expression)
                || expression.length() > 256) return Decision.deny("该工具超出本次任务授权");
        try {
            guard.recheck().run();
            return Decision.allow();
        } catch (RuntimeException invalid) {
            return Decision.deny("任务执行权或授权已失效");
        }
    }
}
