package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.util.JsonUtils;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

public class OrganizationMessages {
    private final OrganizationStore store;
    private final JdbcTemplate db;
    private final OrganizationDirectory directory;
    private final OrganizationAgentService agents;

    OrganizationMessages(OrganizationStore store, OrganizationDirectory directory, OrganizationAgentService agents) {
        this.store = store;
        this.db = store.db;
        this.directory = directory;
        this.agents = agents;
    }

    private static final String VIEW =
            """
        SELECT c.*,m.read_seq,m.visible_from,b.body AS preview FROM im_member m
        JOIN im_conversation c ON c.id=m.conversation_id AND c.tenant_id=m.tenant_id
        LEFT JOIN im_message b ON b.tenant_id=c.tenant_id AND b.conversation_id=c.id AND b.seq=c.last_seq AND b.seq>=m.visible_from
        WHERE m.tenant_id=? AND m.user_id=?
        """;

    List<String> members(String t, String c) {
        return db.queryForList(
                "SELECT user_id FROM im_member WHERE tenant_id=? AND conversation_id=? ORDER BY user_id",
                String.class,
                t,
                c);
    }

    private Map<String, Object> view(
            String u, Map<String, Object> row, List<String> users, Map<String, String> labels) {
        String c = (String) row.get("id"), kind = (String) row.get("kind"), label = (String) row.get("name");
        String agent = (String) row.get("agent_user_id");
        if ("DIRECT".equals(kind))
            label = labels.get(
                    users.stream().filter(id -> !id.equals(u)).findFirst().orElse(u));
        if ("AGENT".equals(kind)) label = labels.get(agent) + "的智能体";
        long last = (long) row.get("last_seq"), read = (long) row.get("read_seq");
        return fields(
                "id",
                c,
                "type",
                kind,
                "name",
                label,
                "memberIds",
                users,
                "ownerId",
                row.get("owner_id"),
                "agentUserId",
                agent,
                "lastSeq",
                last,
                "readSeq",
                read,
                "unread",
                last - read,
                "lastMessage",
                row.get("preview"),
                "updatedAt",
                iso(row.get("updated_at")));
    }

    public List<Map<String, Object>> list(String t, String u) {
        var rows = db.queryForList(VIEW + " ORDER BY c.updated_at DESC,c.id", t, u);
        Map<String, List<String>> members = new HashMap<>();
        db.query(
                """
            SELECT p.conversation_id,p.user_id FROM im_member m
            JOIN im_member p ON m.tenant_id=p.tenant_id AND m.conversation_id=p.conversation_id
            WHERE m.tenant_id=? AND m.user_id=? ORDER BY p.conversation_id,p.user_id
            """,
                rs -> {
                    members.computeIfAbsent(rs.getString(1), key -> new ArrayList<>())
                            .add(rs.getString(2));
                },
                t,
                u);
        Set<String> names = new HashSet<>();
        for (var row : rows) {
            String id = (String) row.get("id");
            if ("DIRECT".equals(row.get("kind"))) names.addAll(members.getOrDefault(id, List.of()));
            if ("AGENT".equals(row.get("kind"))) names.add((String) row.get("agent_user_id"));
        }
        var labels = directory.labels(t, names);
        return rows.stream()
                .filter(row -> members.containsKey(row.get("id")))
                .map(row -> view(u, row, members.get(row.get("id")), labels))
                .toList();
    }

    public Map<String, Object> get(String t, String u, String c) {
        var row = store.one(VIEW + " AND c.id=?", t, u, c);
        var members = members(t, c);
        String agent = (String) row.get("agent_user_id");
        var labels = directory.labels(
                t, agent != null ? List.of(agent) : "DIRECT".equals(row.get("kind")) ? members : List.of());
        return view(u, row, members, labels);
    }

    private Map<String, Object> lock(String t, String c) {
        return store.one("SELECT * FROM im_conversation WHERE tenant_id=? AND id=? FOR UPDATE", t, c);
    }

    private void join(String t, String c, String member, long seq) {
        db.update(
                "INSERT INTO im_member(tenant_id,conversation_id,user_id,visible_from,read_seq) VALUES(?,?,?,?,?)",
                t,
                c,
                member,
                seq + 1,
                seq);
    }

    public Map<String, Object> create(String t, String u, Map<String, Object> body) {
        String type = required(body, "type", 16);
        var users = new TreeSet<>(ids(body, "memberIds"));
        users.add(u);
        String agent = "AGENT".equals(type) ? required(body, "agentUserId", 128) : null;
        String title = "GROUP".equals(type) ? required(body, "name", 200) : "";
        String key =
                switch (type) {
                    case "GROUP" -> null;
                    case "DIRECT" -> {
                        if (users.size() != 2) throw bad("单聊请选择另一位成员");
                        yield OrganizationStore.hash(List.of(type, users));
                    }
                    case "AGENT" -> {
                        if (users.size() != 1 || !agents.publicChatUsers(t).contains(agent)) throw bad("该智能体尚未开放对话");
                        directory.require(t, agent);
                        yield OrganizationStore.hash(List.of(type, u, agent));
                    }
                    default -> throw bad("会话类型不正确");
                };
        for (String id : users) directory.require(t, id);
        return store.tx.execute(tx -> {
            var request = store.reserve(t, u, "conversation", required(body, "clientRequestId", 128), body, uid());
            String c = request.resource();
            if (!request.duplicate()) {
                if (db.update(
                                "INSERT INTO im_conversation(tenant_id,id,name,kind,owner_id,agent_user_id,direct_key,updated_at) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                                t,
                                c,
                                title,
                                type,
                                u,
                                agent,
                                key,
                                now())
                        == 1) {
                    for (String id : users) join(t, c, id, 0);
                    store.notify(t, users, "CONVERSATION", c);
                } else {
                    c = (String) store.one("SELECT id FROM im_conversation WHERE tenant_id=? AND direct_key=?", t, key)
                            .get("id");
                    db.update(
                            "UPDATE org_request SET resource_id=? WHERE tenant_id=? AND user_id=? AND request_key=?",
                            c,
                            t,
                            u,
                            body.get("clientRequestId"));
                }
            }
            return get(t, u, c);
        });
    }

    public Map<String, Object> replace(String t, String u, String c, Map<String, Object> body) {
        var next = new TreeSet<>(ids(body, "memberIds"));
        next.add(u);
        for (var id : next) directory.require(t, id);
        return store.tx.execute(tx -> {
            var row = lock(t, c);
            if (!"GROUP".equals(row.get("kind")) || !u.equals(row.get("owner_id"))) throw denied();
            var before = members(t, c);
            for (var member : before) if (!next.contains(member)) remove(t, c, member);
            for (var member : next) if (!before.contains(member)) join(t, c, member, (long) row.get("last_seq"));
            next.addAll(before);
            store.notify(t, next, "MEMBERS", c);
            return get(t, u, c);
        });
    }

    private void remove(String t, String c, String u) {
        db.update("DELETE FROM im_member WHERE tenant_id=? AND conversation_id=? AND user_id=?", t, c, u);
    }

    public void leave(String t, String u, String c) {
        store.tx.executeWithoutResult(tx -> {
            var row = lock(t, c);
            if (!"GROUP".equals(row.get("kind")) || u.equals(row.get("owner_id"))) throw bad("仅普通群成员可以退出");
            var users = members(t, c);
            if (!users.contains(u)) throw missing();
            remove(t, c, u);
            store.notify(t, users, "MEMBERS", c);
        });
    }

    void source(String t, String u, String c, String message) {
        var entry = store.one(
                "SELECT visible_from FROM im_member WHERE tenant_id=? AND user_id=? AND conversation_id=?", t, u, c);
        if (message != null)
            store.one(
                    "SELECT id FROM im_message WHERE tenant_id=? AND conversation_id=? AND id=? AND seq>=?",
                    t,
                    c,
                    message,
                    entry.get("visible_from"));
    }

    private Map<String, Object> message(Map<String, Object> m) {
        return fields(
                "id",
                m.get("id"),
                "seq",
                m.get("seq"),
                "conversationId",
                m.get("conversation_id"),
                "senderId",
                m.get("sender_id"),
                "senderName",
                m.get("sender_name"),
                "senderType",
                m.get("sender_type"),
                "text",
                m.get("body"),
                "createdAt",
                iso(m.get("created_at")),
                "replyToId",
                m.get("reply_to_id"),
                "workItemId",
                m.get("work_item_id"),
                "workStatus",
                m.get("work_status"),
                "mentionIds",
                JsonUtils.parseList((String) m.get("mentions"), String.class));
    }

    public List<Map<String, Object>> history(String t, String u, String c, Long before, Long after, int limit) {
        if (before != null && after != null) throw bad("请选择一个翻页方向");
        source(t, u, c, null);
        var rows = db.queryForList(
                """
            SELECT b.*, w.status AS work_status FROM im_message b
            JOIN im_member m ON m.tenant_id=b.tenant_id AND m.conversation_id=b.conversation_id AND b.seq>=m.visible_from
            LEFT JOIN org_work_item w ON w.tenant_id=b.tenant_id AND w.id=b.work_item_id
            WHERE m.tenant_id=? AND m.user_id=? AND b.conversation_id=? AND b.seq<? AND b.seq>?
            ORDER BY b.seq
            """
                        + (after == null ? " DESC" : " ASC") + " LIMIT ?",
                t,
                u,
                c,
                before == null ? Long.MAX_VALUE : before,
                after == null ? 0 : after,
                Math.clamp(limit, 1, 200));
        if (after == null) Collections.reverse(rows);
        return rows.stream().map(this::message).toList();
    }

    public Map<String, Object> send(String t, String u, String c, Map<String, Object> body) {
        String text = required(body, "text", 12000), reply = id(body, "replyToId");
        var mentions = ids(body, "mentionIds");
        return store.tx.execute(tx -> {
            var row = lock(t, c);
            source(t, u, c, reply);
            var request = store.reserve(t, u, "message:" + c, required(body, "clientMessageId", 128), body, uid());
            if (!request.duplicate()) {
                var users = members(t, c);
                if (!users.containsAll(mentions)) throw bad("只能提及会话内成员");
                String agent = (String) row.get("agent_user_id");
                if ("GROUP".equals(row.get("kind"))) {
                    agent = id(body, "agentUserId");
                    if (agent != null && !users.contains(agent)) throw bad("该智能体所属成员不在群中");
                }
                append(t, c, request.resource(), u, directory.label(t, u), "USER", text, reply, mentions, null);
                if (agent != null) {
                    var policy = OrganizationAgentPolicy.read(db, t, agent);
                    if (!policy.enabled() || !policy.publicChat()) throw bad("该智能体尚未开放对话");
                    directory.require(t, agent);
                    store.enqueue(
                            t,
                            "CHAT",
                            agent,
                            c,
                            0,
                            fields(
                                    "sender",
                                    u,
                                    "question",
                                    text,
                                    "message",
                                    request.resource(),
                                    "policyVersion",
                                    policy.version()));
                }
            }
            source(t, u, c, request.resource());
            return message(store.one(
                    "SELECT * FROM im_message WHERE tenant_id=? AND conversation_id=? AND id=?",
                    t,
                    c,
                    request.resource()));
        });
    }

    boolean validChat(String t, String c, String agent, String sender, String message) {
        return !db.queryForList(
                        """
            SELECT b.id FROM im_message b JOIN im_member m ON m.tenant_id=b.tenant_id AND m.conversation_id=b.conversation_id
            JOIN im_conversation v ON v.tenant_id=b.tenant_id AND v.id=b.conversation_id
            WHERE b.tenant_id=? AND b.conversation_id=? AND b.id=? AND m.user_id=? AND m.visible_from<=b.seq
            AND (v.agent_user_id=? OR (v.kind='GROUP' AND EXISTS(SELECT 1 FROM im_member a
                WHERE a.tenant_id=b.tenant_id AND a.conversation_id=b.conversation_id AND a.user_id=? AND a.visible_from<=b.seq)))
            """,
                        t,
                        c,
                        message,
                        sender,
                        agent,
                        agent)
                .isEmpty();
    }

    void reply(String t, String c, String agent, Map<String, Object> payload, String answer, boolean failed) {
        lock(t, c);
        String message = id(payload, "message");
        if (!validChat(t, c, agent, id(payload, "sender"), message)) return;
        append(
                t,
                c,
                uid(),
                failed ? "system" : agent,
                failed ? "系统" : directory.label(t, agent) + "的智能体",
                failed ? "SYSTEM" : "AGENT",
                answer,
                message,
                Set.of(),
                null);
    }

    void card(String t, String c, String work) {
        if (c == null) return;
        lock(t, c);
        append(t, c, uid(), "system", "组织协作", "SYSTEM", "协作任务", null, Set.of(), work);
    }

    private void append(
            String t,
            String c,
            String id,
            String sender,
            String label,
            String kind,
            String text,
            String reply,
            Set<String> mentions,
            String work) {
        long at = now();
        db.update("UPDATE im_conversation SET last_seq=last_seq+1,updated_at=? WHERE tenant_id=? AND id=?", at, t, c);
        long seq =
                db.queryForObject("SELECT last_seq FROM im_conversation WHERE tenant_id=? AND id=?", Long.class, t, c);
        db.update(
                "INSERT INTO im_message(tenant_id,conversation_id,id,seq,sender_id,sender_name,sender_type,body,reply_to_id,mentions,work_item_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                t,
                c,
                id,
                seq,
                sender,
                label,
                kind,
                text,
                reply,
                JsonUtils.toJson(mentions),
                work,
                at);
        if ("USER".equals(kind))
            db.update(
                    "UPDATE im_member SET read_seq=? WHERE tenant_id=? AND conversation_id=? AND user_id=?",
                    seq,
                    t,
                    c,
                    sender);
        store.notify(t, members(t, c), "MESSAGE", c);
    }

    public void read(String t, String u, String c, long seq) {
        store.tx.executeWithoutResult(tx -> {
            var row = lock(t, c);
            source(t, u, c, null);
            if (seq < 0 || seq > (long) row.get("last_seq")) throw bad("已读序号无效");
            if (db.update(
                            "UPDATE im_member SET read_seq=? WHERE tenant_id=? AND conversation_id=? AND user_id=? AND read_seq<?",
                            seq,
                            t,
                            c,
                            u,
                            seq)
                    == 1) store.notify(t, List.of(u), "READ", c);
        });
    }
}
