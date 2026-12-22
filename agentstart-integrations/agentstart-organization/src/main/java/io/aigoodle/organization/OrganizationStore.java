package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class OrganizationStore {
    final JdbcTemplate db;
    final TransactionTemplate tx;

    OrganizationStore(JdbcTemplate db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    static String hash(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(JsonUtils.toJson(value).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    Map<String, Object> one(String sql, Object... args) {
        return db.queryForList(sql, args).stream().findFirst().orElseThrow(OrganizationSupport::missing);
    }

    record Request(String resource, boolean duplicate) {}

    Request reserve(
            String tenant, String user, String operation, String key, Map<String, Object> body, String resource) {
        String signature = hash(List.of(operation, new TreeMap<>(body)));
        if (db.update(
                        "INSERT INTO org_request (tenant_id,user_id,request_key,digest,resource_id,created_at) VALUES(?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                        tenant,
                        user,
                        key,
                        signature,
                        resource,
                        now())
                == 1) return new Request(resource, false);
        var previous =
                one("SELECT * FROM org_request WHERE tenant_id=? AND user_id=? AND request_key=?", tenant, user, key);
        if (!signature.equals(previous.get("digest"))) throw conflict();
        return new Request((String) previous.get("resource_id"), true);
    }

    // A card, its task and any changes of assignee may notify overlapping sets.
    // Lock user cursors in one order across the entire transaction, after business rows.
    private record Update(String tenant, String user, String type, String resource) {}

    private final class Delivery implements TransactionSynchronization {
        final OrganizationStore owner = OrganizationStore.this;
        final List<Update> updates = new ArrayList<>();

        @Override
        public void beforeCommit(boolean readOnly) {
            updates.sort(Comparator.comparing(Update::tenant).thenComparing(Update::user));
            for (var change : updates) publish(change);
        }
    }

    void notify(String tenant, Collection<String> recipients, String type, String resource) {
        var delivery = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(s -> s instanceof Delivery d && d.owner == this)
                .map(Delivery.class::cast)
                .findFirst()
                .orElseGet(() -> {
                    var pending = new Delivery();
                    TransactionSynchronizationManager.registerSynchronization(pending);
                    return pending;
                });
        for (var id : new LinkedHashSet<>(recipients))
            if (!blank(id)) delivery.updates.add(new Update(tenant, id, type, resource));
    }

    private void publish(Update change) {
        String tenant = change.tenant, id = change.user, type = change.type, resource = change.resource;
        db.update(
                "INSERT INTO org_user_cursor(tenant_id,user_id,last_seq) VALUES(?,?,0) ON CONFLICT DO NOTHING",
                tenant,
                id);
        db.update("UPDATE org_user_cursor SET last_seq=last_seq+1 WHERE tenant_id=? AND user_id=?", tenant, id);
        db.update(
                """
                INSERT INTO org_user_event(tenant_id,user_id,seq,kind,resource_id,created_at)
                SELECT tenant_id,user_id,last_seq,?,?,? FROM org_user_cursor WHERE tenant_id=? AND user_id=?
                """,
                type,
                resource,
                now(),
                tenant,
                id);
    }

    public Map<String, Object> summary(String t, String u) {
        long messages = db.queryForObject(
                """
            SELECT COALESCE(sum(c.last_seq-m.read_seq),0) FROM im_member m JOIN im_conversation c
            ON c.tenant_id=m.tenant_id AND c.id=m.conversation_id WHERE m.tenant_id=? AND m.user_id=?
            """,
                Long.class,
                t,
                u);
        int tasks = db.queryForObject(
                """
            SELECT count(*) FROM org_work_item WHERE tenant_id=? AND
            (assignee_user_id=? OR supervisor_id=? OR (assignee_user_id IS NULL AND requester_user_id=?))
            AND status NOT IN ('COMPLETED','CANCELLED','EXPIRED','REJECTED')
            AND (due_at IS NULL OR due_at>?)
            """,
                Integer.class,
                t,
                u,
                u,
                u,
                now());
        return fields("pending", tasks, "unread", messages);
    }

    public Map<String, Object> updatePolicy(
            String t, String u, Map<String, Object> input, OrganizationAgentService agents) {
        return tx.execute(status -> {
            var result = agents.update(t, u, input);
            notify(t, List.of(u), "POLICY", u);
            return result;
        });
    }

    public List<Map<String, Object>> events(String tenant, String user, long after) {
        return db.query(
                "SELECT * FROM org_user_event WHERE tenant_id=? AND user_id=? AND seq>? ORDER BY seq LIMIT 100",
                (rs, i) -> fields(
                        "cursor",
                        rs.getLong("seq"),
                        "type",
                        rs.getString("kind"),
                        "resourceId",
                        rs.getString("resource_id")),
                tenant,
                user,
                after);
    }

    void enqueue(String tenant, String kind, String user, String resource, long version, Map<String, Object> body) {
        db.update(
                "INSERT INTO org_job (tenant_id,id,kind,user_id,resource_id,payload,expected_version,available_at) VALUES(?,?,?,?,?,?,?,?)",
                tenant,
                uid(),
                kind,
                user,
                resource,
                JsonUtils.toJson(body),
                version,
                now());
    }
}
