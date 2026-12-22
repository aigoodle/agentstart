package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationAgentPolicy.*;
import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.entity.AppMode;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.channel.ChannelAgentBindingService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.directory.DepartmentDirectoryProvider;
import io.aigoodle.common.directory.UserDirectoryProvider;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.memory.MemoryManager;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Self-service grants, shared assignment and the narrow execution boundary used by organization workers. */
public class OrganizationAgentService {
    private final JdbcTemplate jdbc;
    private final OrganizationDirectory directory;
    private final AssignmentService assignments;
    private final SkillEvidence skills;
    private final OrganizationAgentExecution execution;
    private final ChannelAgentBindingService bindings;
    private final AgentVersionService versions;
    private final AgentService agents;

    public OrganizationAgentService(
            JdbcTemplate jdbc,
            UserDirectoryProvider users,
            DepartmentDirectoryProvider departments,
            ChannelAgentBindingService bindings,
            AgentVersionService versions,
            AgentRuntimeRegistry runtime,
            MemoryManager memory,
            AgentService agents) {
        this.jdbc = jdbc;
        this.directory = new OrganizationDirectory(users, departments);
        this.bindings = bindings;
        this.versions = versions;
        this.agents = agents;
        this.assignments = new AssignmentService(jdbc, users, departments);
        this.skills = new SkillEvidence(jdbc, runtime, memory);
        this.execution = new OrganizationAgentExecution(jdbc, directory, runtime, this::published);
    }

    public record Result(
            String text, String runId, String appId, String versionId, long policyVersion, boolean autoComplete) {}

    private void self(String tenant, String user) {
        var caller = principal();
        if (!tenant.equals(caller.getTenantId()) || !user.equals(caller.getUserId())) throw denied();
        directory.require(tenant, user);
    }

    /** Evaluate catalog access using the same directory-derived grants as the worker, without browser/admin scopes. */
    public Map<String, Object> me(String tenant, String user) {
        self(tenant, user);
        return UserContextHolder.callAs(directory.executionUser(tenant, user), () -> {
            var policy = read(jdbc, tenant, user);
            var choices = new ArrayList<Map<String, Object>>();
            for (var app : agents.list(tenant)) {
                if (!available(tenant, app)) continue;
                var active = versions.current(tenant, app.getId());
                if (active != null)
                    choices.add(fields("id", app.getId(), "name", app.getName(), "versionId", active.getId()));
            }
            String appId = policy.appId();
            String versionId = policy.versionId();
            String source = appId.isEmpty() ? "NONE" : "PERSONAL";
            if (policy.version() == 0) {
                var channel = bindings.employee(tenant, user);
                if (channel != null
                        && channel.enabled()
                        && tenant.equals(channel.tenantId())
                        && user.equals(channel.employeeId())) {
                    for (var choice : choices) {
                        if (!choice.get("id").equals(channel.agentId())) continue;
                        appId = channel.agentId();
                        versionId = blank(channel.agentVersionId())
                                ? (String) choice.get("versionId")
                                : channel.agentVersionId();
                        source = "CHANNEL";
                    }
                }
            }
            return fields(
                    "version",
                    policy.version(),
                    "appId",
                    appId,
                    "versionId",
                    versionId,
                    "bindingSource",
                    source,
                    "mode",
                    policy.mode(),
                    "paused",
                    policy.paused(),
                    "publicChat",
                    policy.publicChat(),
                    "allowCalculator",
                    policy.allowCalculator(),
                    "taskTypes",
                    policy.taskTypes(),
                    "skills",
                    policy.skills(),
                    "apps",
                    choices,
                    "evidence",
                    skills.recent(tenant, user));
        });
    }

    @Transactional
    public Map<String, Object> update(String tenant, String user, Map<String, Object> input) {
        self(tenant, user);
        var original = read(jdbc, tenant, user);
        String selected = string(input, "appId", original.appId());
        String version = string(input, "versionId", selected.equals(original.appId()) ? original.versionId() : "");
        if (original.version() == 0 && !selected.isEmpty() && version.isEmpty()) {
            var channel = bindings.employee(tenant, user);
            if (channel != null
                    && channel.enabled()
                    && tenant.equals(channel.tenantId())
                    && user.equals(channel.employeeId())
                    && selected.equals(channel.agentId())
                    && !blank(channel.agentVersionId())) version = channel.agentVersionId();
        }
        // Changing the template pins an accessible immutable version, independent of later releases.
        if (selected.isEmpty()) version = "";
        else if (version.isBlank() || !selected.equals(original.appId()) || !version.equals(original.versionId())) {
            String pin = version;
            version = UserContextHolder.callAs(directory.executionUser(tenant, user), () -> {
                if (!available(tenant, agents.require(tenant, selected))) throw bad("该智能体未发布或已停用");
                return versions.requireRunnable(tenant, selected, pin.isEmpty() ? null : pin)
                        .getId();
            });
        }
        var next = original.next(input, selected, version);
        // Disabling an existing binding must also succeed after version withdrawal.
        if (next.enabled() && (next.publicChat() || !HUMAN.equals(next.mode()))) published(tenant, user, next);
        next.save(jdbc, tenant, user);
        return me(tenant, user);
    }

    public Set<String> publicChatUsers(String tenant) {
        return Set.copyOf(jdbc.queryForList(
                "select user_id from org_agent_policy where tenant_id=? and chat_enabled=true", String.class, tenant));
    }

    public Map<String, Object> suggestions(String tenant, String user) {
        self(tenant, user);
        return Map.of(
                "skills", skills.suggest(tenant, user, read(jdbc, tenant, user).skills()));
    }

    public Map<String, Object> preview(String tenant, String requester, Map<String, Object> input) {
        self(tenant, requester);
        return assignments.preview(
                directory.require(tenant, requester), input, query -> execution.route(tenant, requester, query));
    }

    /** No network/model call is permitted during a transactional assignment. */
    public String resolve(String tenant, String requester, Map<String, Object> input) {
        var selection = assignments.preview(directory.require(tenant, requester), input, null);
        return (String) selection.get("recommendedUserId");
    }

    public String mode(String tenant, String user, String requestedMode, String taskType) {
        if (blank(user) || HUMAN.equals(requestedMode)) return HUMAN;
        var policy = read(jdbc, tenant, user);
        String mode = policy.effective(requestedMode, taskType);
        if (!HUMAN.equals(mode)) {
            try {
                var definition = published(tenant, user, policy);
                if (AUTO.equals(mode)
                        && "math.calculate".equals(taskType)
                        && !OrganizationAgentExecution.canCalculate(policy, definition)) return DRAFT;
            } catch (RuntimeException unavailable) {
                return HUMAN;
            }
        }
        return mode;
    }

    /** The work-item transaction holds this lock until the result is committed or rejected. */
    @Transactional
    public void checkCurrent(String tenant, String user, long policyVersion) {
        var found = jdbc.query(
                "select policy_json from org_agent_policy where tenant_id=? and user_id=? and version=? for update",
                (rs, i) -> JsonUtils.parse(rs.getString(1), OrganizationAgentPolicy.class),
                tenant,
                user,
                policyVersion);
        if (found.isEmpty() || !found.getFirst().enabled()) throw stale();
        published(tenant, user, found.getFirst());
    }

    public Result execute(
            String tenant,
            String userId,
            String taskId,
            String taskType,
            String mode,
            String title,
            String details,
            Consumer<String> onRunStarted,
            BooleanSupplier stillAssigned) {
        return execution.execute(tenant, userId, taskId, taskType, mode, title, details, onRunStarted, stillAssigned);
    }

    public Result chat(String tenant, String userId, String question, BooleanSupplier stillAssigned) {
        return execution.chat(tenant, userId, question, stillAssigned);
    }

    public void accepted(
            String tenant, String userId, String taskId, String taskType, String contribution, String runId) {
        skills.accepted(tenant, userId, taskId, taskType, contribution, runId);
    }

    private AgentDefinition published(String tenant, String user, OrganizationAgentPolicy grant) {
        return UserContextHolder.callAs(directory.executionUser(tenant, user), () -> {
            if (!grant.enabled() || !available(tenant, agents.require(tenant, grant.appId()))) throw denied();
            var definition = versions.definition(tenant, grant.appId(), grant.versionId());
            if (!tenant.equals(definition.getTenantId())
                    || !grant.appId().equals(definition.getId())
                    || !Set.of("NATIVE", "AGENTSCOPE").contains(definition.getRuntimeType())
                    || !Set.of("", "default", "agentScopeAgentFactory")
                            .contains(Objects.toString(definition.getRuntimeRef(), ""))) throw denied();
            return definition;
        });
    }

    private static boolean available(String tenant, AppEntity app) {
        return app != null
                && tenant.equals(app.getTenantId())
                && AppMode.from(app.getMode()).isAgent()
                && Boolean.TRUE.equals(app.getPublished())
                && !"disabled".equalsIgnoreCase(app.getStatus());
    }
}
