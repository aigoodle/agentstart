package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.directory.DepartmentDirectoryProvider;
import io.aigoodle.common.directory.DepartmentInfo;
import io.aigoodle.common.directory.UserDirectoryProvider;
import io.aigoodle.common.directory.UserInfo;
import io.aigoodle.common.directory.UserQuery;
import io.aigoodle.common.util.JsonUtils;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** The directory sets eligibility. A model can suggest a single ordinal from the rule shortlist, never a user ID. */
final class AssignmentService {
    private final UserDirectoryProvider users;
    private final DepartmentDirectoryProvider departments;
    private final NamedParameterJdbcTemplate db;

    AssignmentService(JdbcTemplate jdbc, UserDirectoryProvider users, DepartmentDirectoryProvider departments) {
        this.users = users;
        this.departments = departments;
        this.db = new NamedParameterJdbcTemplate(jdbc);
    }

    record Candidate(
            UserInfo member,
            List<String> tags,
            List<String> matches,
            List<String> reasons,
            int accepted,
            int open,
            long last) {
        String id() {
            return member.id();
        }

        Map<String, Object> view() {
            return fields("userId", id(), "name", name(member), "reasons", reasons);
        }
    }

    Map<String, Object> preview(UserInfo requester, Map<String, Object> input, Function<String, String> route) {
        var assignment = object(input, "assignment");
        String mode = required(assignment, "mode", 32);
        var pool = pool(requester, assignment, mode);
        String type = id(input, "taskType");
        var requested = assignment.get("skills") == null
                ? List.<String>of()
                : OrganizationAgentPolicy.labels(assignment.get("skills"), false);
        String title = field(input, "title", 200);
        List<Candidate> shortlist =
                rank(requester.tenantId(), mode, pool, requested, type, Objects.toString(title, ""));
        String status = "OFF";
        String selected = null;
        if (!shortlist.isEmpty()) {
            Candidate first = shortlist.getFirst();
            boolean evidence = first.accepted() > 0 || !first.matches().isEmpty();
            if (!mode.equals("SMART") || evidence) selected = first.id();
            if (mode.equals("SMART") && Boolean.TRUE.equals(assignment.get("useLlm")) && route != null) {
                status = "ABSTAIN";
                if (shortlist.size() > 1
                        && shortlist.stream()
                                .anyMatch(c -> c.accepted() > 0 || !c.tags().isEmpty())) {
                    // Only share matching, explicitly published labels and checks. No member IDs, private tasks or
                    // workloads.
                    var options = new ArrayList<Map<String, Object>>();
                    for (var candidate : shortlist) {
                        options.add(fields(
                                "option",
                                options.size() + 1,
                                "skills",
                                candidate.tags().stream().limit(12).toList(),
                                "similarWork",
                                candidate.accepted() > 0));
                    }
                    var query = fields("title", title, "type", type, "skills", requested, "options", options);
                    try {
                        var response = route.apply(JsonUtils.toJson(query));
                        if (response != null
                                && response.matches("[1-5]")
                                && Integer.parseInt(response) <= shortlist.size()) {
                            Candidate choice = shortlist.get(Integer.parseInt(response) - 1);
                            if (choice.accepted() > 0 || !choice.tags().isEmpty()) {
                                status = "APPLIED";
                                selected = choice.id();
                                if (choice.matches().isEmpty()) choice.reasons().add("模型参考了成员公开的能力标签");
                            }
                        }
                    } catch (RuntimeException unavailable) {
                        status = "UNAVAILABLE";
                    }
                }
            }
        }
        var result = fields(
                "candidates",
                shortlist.stream().map(Candidate::view).toList(),
                "source",
                selected == null ? "NONE" : "APPLIED".equals(status) ? "LLM" : "RULE",
                "llmStatus",
                status);
        result.put("recommendedUserId", selected);
        return result;
    }

    private List<UserInfo> pool(UserInfo requester, Map<String, Object> rules, String mode) {
        String tenant = requester.tenantId();
        String department = id(rules, "departmentId");
        String role = id(rules, "roleId");
        if ("USER".equals(mode)) return member(tenant, required(rules, "userId", 128));
        if ("DEPARTMENT_LEADER".equals(mode)) {
            String departmentId = department == null ? requester.primaryDepartmentId() : department;
            if (blank(departmentId)) return List.of();
            String leader = department(tenant, departmentId)
                    .map(DepartmentInfo::leaderUserId)
                    .orElse(null);
            return blank(leader) ? List.of() : member(tenant, leader);
        }
        if (!"ROLE".equals(mode) && !"SMART".equals(mode)) throw bad("无效的指派方式");
        if ("ROLE".equals(mode) && blank(role)) throw bad("按角色指派需要指定角色");
        if (department != null && department(tenant, department).isEmpty()) return List.of();
        Map<String, UserInfo> result = new LinkedHashMap<>();
        for (int page = 1; page <= 50; page++) {
            var query = new UserQuery(null, null, page, UserQuery.MAX_PAGE_SIZE);
            var batch = department == null
                    ? users.searchUsers(tenant, query)
                    : users.findUsersByDepartment(tenant, List.of(department), false, query);
            for (var user : batch.items()) {
                if (!active(user, tenant) || (role != null && !user.roleIds().contains(role))) continue;
                if (department != null
                        && !department.equals(user.primaryDepartmentId())
                        && !user.departmentIds().contains(department)) continue;
                result.putIfAbsent(user.id(), user);
            }
            if ((long) batch.page() * batch.size() >= batch.total()
                    || batch.items().isEmpty()) return List.copyOf(result.values());
        }
        throw bad("候选范围过大，请指定部门或成员");
    }

    private Optional<DepartmentInfo> department(String tenant, String id) {
        return departments
                .findDepartment(tenant, id)
                .filter(d -> tenant.equals(d.tenantId())
                        && id.equals(d.id())
                        && d.status() != null
                        && Set.of("ACTIVE", "ENABLED", "NORMAL", "1")
                                .contains(d.status().toUpperCase(Locale.ROOT)));
    }

    private List<UserInfo> member(String tenant, String id) {
        return users.findUser(tenant, id).filter(u -> active(u, tenant) && id.equals(u.id())).stream()
                .toList();
    }

    private List<Candidate> rank(
            String tenant, String mode, List<UserInfo> members, List<String> skills, String type, String title) {
        if (members.isEmpty()) return List.of();
        if (mode.equals("USER") || mode.equals("DEPARTMENT_LEADER"))
            return List.of(new Candidate(
                    members.getFirst(),
                    List.of(),
                    List.of(),
                    List.of(mode.equals("USER") ? "指定成员" : "部门负责人"),
                    0,
                    0,
                    0));
        var params = fields(
                "tenant",
                tenant,
                "members",
                members.stream().map(UserInfo::id).toList(),
                "since",
                now() - Duration.ofDays(365).toMillis(),
                "type",
                type == null ? "" : type);
        var tags = new HashMap<String, List<String>>();
        var load = new HashMap<String, Integer>();
        var last = new HashMap<String, Long>();
        var accepted = new HashMap<String, Integer>();
        var tools = new HashSet<String>();
        db.query(
                """
                select user_id,policy_json from org_agent_policy where tenant_id=:tenant and user_id in (:members)
                """,
                params,
                rs -> {
                    tags.put(
                            rs.getString(1),
                            JsonUtils.parse(rs.getString(2), OrganizationAgentPolicy.class)
                                    .skills());
                });
        db.query(
                """
                select assignee_user_id,sum(case when status in ('COMPLETED','REJECTED','CANCELLED','EXPIRED') then 0 else 1 end),
                       max(updated_at) from org_work_item where tenant_id=:tenant and assignee_user_id in (:members)
                group by assignee_user_id
                """,
                params,
                rs -> {
                    load.put(rs.getString(1), rs.getInt(2));
                    last.put(rs.getString(1), rs.getLong(3));
                });
        db.query(
                """
                select user_id,source,count(*) from org_skill_evidence where tenant_id=:tenant and user_id in (:members)
                and ((source='TASK' and skill=:type) or (source='TOOL' and skill='计算器'))
                and contribution in ('HUMAN','HUMAN_REVIEW') and created_at>=:since
                group by user_id,source
                """,
                params,
                rs -> {
                    if ("TASK".equals(rs.getString(2))) accepted.put(rs.getString(1), rs.getInt(3));
                    else tools.add(rs.getString(1));
                });
        List<Candidate> ranked = new ArrayList<>();
        for (var u : members) {
            List<String> confirmed = tags.getOrDefault(u.id(), List.of());
            var matches = new ArrayList<>(confirmed.stream()
                    .filter(tag -> skills.contains(tag) || tag.equals(type) || title.contains(tag))
                    .toList());
            var reasons = new ArrayList<String>();
            reasons.add(mode.equals("ROLE") ? "符合岗位要求" : "符合候选范围");
            if (!matches.isEmpty()) reasons.add("技能匹配 · " + String.join("、", matches));
            if (accepted.containsKey(u.id())) reasons.add("近一年有同类验收记录");
            if (tools.contains(u.id())
                    && ("math.calculate".equals(type) || skills.contains("计算器") || title.contains("计算器"))) {
                reasons.add("曾参与验收通过的计算器任务");
                if (!matches.contains("计算器")) matches.add("计算器");
            }
            ranked.add(new Candidate(
                    u,
                    confirmed,
                    matches,
                    reasons,
                    accepted.getOrDefault(u.id(), 0),
                    load.getOrDefault(u.id(), 0),
                    last.getOrDefault(u.id(), 0L)));
        }
        // Prefer proven experience, then matches. Saturate experience so incumbents do not monopolize work.
        Comparator<Candidate> byLoad = Comparator.comparingInt(Candidate::open)
                .thenComparingLong(Candidate::last)
                .thenComparing(Candidate::id);
        Comparator<Candidate> bySkill = Comparator.comparing((Candidate c) -> c.accepted() > 0)
                .thenComparingInt(c -> c.matches().size())
                .reversed();
        ranked.sort(mode.equals("ROLE") && skills.isEmpty() ? byLoad : bySkill.thenComparing(byLoad));
        return ranked.stream().limit(5).toList();
    }
}
