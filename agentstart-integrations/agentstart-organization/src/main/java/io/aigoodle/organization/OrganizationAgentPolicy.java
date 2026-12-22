package io.aigoodle.organization;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** A personal grant never changes the administrator's channel routing configuration. */
record OrganizationAgentPolicy(
        long version,
        String appId,
        String versionId,
        String mode,
        boolean paused,
        boolean publicChat,
        boolean allowCalculator,
        List<String> taskTypes,
        List<String> skills) {
    static final String HUMAN = "HUMAN_ONLY";
    static final String DRAFT = "DRAFT_CONFIRM";
    static final String AUTO = "AUTO_LIMITED";
    private static final Set<String> MODES = Set.of(HUMAN, DRAFT, AUTO);
    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N} ._+#/-]{1,48}");
    private static final Pattern TYPE = Pattern.compile("[\\p{L}\\p{N}._/-]{1,96}");

    static OrganizationAgentPolicy read(JdbcTemplate db, String tenant, String user) {
        return db
                .query(
                        "select policy_json from org_agent_policy where tenant_id=? and user_id=?",
                        (rs, i) -> JsonUtils.parse(rs.getString(1), OrganizationAgentPolicy.class),
                        tenant,
                        user)
                .stream()
                .findFirst()
                .orElseGet(
                        () -> new OrganizationAgentPolicy(0, "", "", HUMAN, false, false, false, List.of(), List.of()));
    }

    void save(JdbcTemplate db, String tenant, String user) {
        String json = JsonUtils.toJson(this);
        long now = System.currentTimeMillis();
        boolean chatEnabled = enabled() && publicChat;
        try {
            if (version == 1) {
                db.update(
                        "insert into org_agent_policy (tenant_id,user_id,version,policy_json,chat_enabled,updated_at) values (?,?,?,?,?,?)",
                        tenant,
                        user,
                        version,
                        json,
                        chatEnabled,
                        now);
            } else if (db.update(
                            "update org_agent_policy set version=?,policy_json=?,chat_enabled=?,updated_at=? where tenant_id=? and user_id=? and version=?",
                            version,
                            json,
                            chatEnabled,
                            now,
                            tenant,
                            user,
                            version - 1)
                    != 1) throw stale();
            db.update(
                    "insert into org_agent_policy_event (tenant_id,user_id,version,policy_json,created_at) values (?,?,?,?,?)",
                    tenant,
                    user,
                    version,
                    json,
                    now);
        } catch (DuplicateKeyException conflict) {
            throw stale();
        }
    }

    OrganizationAgentPolicy next(Map<String, Object> input, String selected, String pinned) {
        if (!(input.get("expectedVersion") instanceof Number expected)
                || !expected.toString().equals(Long.toString(version))) {
            throw stale();
        }
        String requested = string(input, "mode", mode);
        if (!MODES.contains(requested)) throw invalid("不支持的代办方式");
        boolean suspended = bool(input, "paused", paused);
        boolean chat = bool(input, "publicChat", publicChat);
        if (selected.isBlank() && !suspended && (chat || !HUMAN.equals(requested))) throw invalid("请先选择可用的已发布智能体");
        return new OrganizationAgentPolicy(
                version + 1,
                selected,
                pinned,
                requested,
                suspended,
                chat,
                bool(input, "allowCalculator", allowCalculator),
                input.containsKey("taskTypes") ? labels(input.get("taskTypes"), true) : taskTypes,
                input.containsKey("skills") ? labels(input.get("skills"), false) : skills);
    }

    boolean enabled() {
        return !paused && !appId.isBlank() && !versionId.isBlank();
    }

    String effective(String requested, String taskType) {
        if (!enabled()
                || HUMAN.equals(mode)
                || (!DRAFT.equals(requested) && !AUTO.equals(requested))
                || (!taskTypes.isEmpty() && !taskTypes.contains(taskType))) return HUMAN;
        if (AUTO.equals(mode)
                && AUTO.equals(requested)
                && ("work.summary".equals(taskType) || (allowCalculator && "math.calculate".equals(taskType))))
            return AUTO;
        return DRAFT;
    }

    static List<String> labels(Object raw, boolean taskTypes) {
        if (!(raw instanceof List<?> values) || values.size() > 32) throw invalid("请提供至多 32 个标签");
        var result = new LinkedHashSet<String>();
        for (Object item : values) {
            if (!(item instanceof String label)
                    || !(taskTypes ? TYPE : LABEL).matcher(label.strip()).matches()) throw invalid("任务类型或技能标签无效");
            result.add(label.strip());
        }
        return List.copyOf(result);
    }

    static String string(Map<String, Object> map, String key, String fallback) {
        if (!map.containsKey(key)) return fallback;
        if (!(map.get(key) instanceof String str) || str.length() > 128) throw invalid("无效的字段 " + key);
        return str.strip();
    }

    static boolean bool(Map<String, Object> args, String key, boolean existing) {
        if (!args.containsKey(key)) return existing;
        if (args.get(key) instanceof Boolean value) return value;
        throw invalid("无效的开关 " + key);
    }

    static PlatformException invalid(String reason) {
        return OrganizationSupport.bad(reason);
    }

    static PlatformException stale() {
        return OrganizationSupport.conflict();
    }
}
