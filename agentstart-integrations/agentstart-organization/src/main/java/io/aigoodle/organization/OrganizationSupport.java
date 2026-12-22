package io.aigoodle.organization;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.directory.UserInfo;
import io.aigoodle.common.exception.PlatformException;
import java.time.Instant;
import java.util.*;

final class OrganizationSupport {
    private OrganizationSupport() {}

    static PlatformException bad(String message) {
        return new PlatformException("bad_request", message, null);
    }

    static PlatformException denied() {
        return new PlatformException("forbidden", "当前账号无权执行此操作", null);
    }

    static PlatformException conflict() {
        return new PlatformException("conflict", "内容已更新，请刷新后重新操作", null);
    }

    static PlatformException missing() {
        return new PlatformException("not_found", "记录不存在或已不可见", null);
    }

    static CurrentUser principal() {
        var u = UserContextHolder.get();
        if (u == null || blank(u.getTenantId()) || blank(u.getUserId()) || u.getPrincipalType() != PrincipalType.USER)
            throw new PlatformException("unauthorized", "请以组织成员身份登录", null);
        return u;
    }

    static boolean active(UserInfo u, String t) {
        return u != null
                && t.equals(u.tenantId())
                && !blank(u.id())
                && u.status() != null
                && Set.of("ACTIVE", "ENABLED", "NORMAL", "1")
                        .contains(u.status().toUpperCase(Locale.ROOT));
    }

    static String name(UserInfo u) {
        return !blank(u.displayName()) ? u.displayName() : !blank(u.username()) ? u.username() : u.id();
    }

    static long now() {
        return System.currentTimeMillis();
    }

    static String uid() {
        return UUID.randomUUID().toString();
    }

    static String iso(Object ms) {
        return ms instanceof Number n ? Instant.ofEpochMilli(n.longValue()).toString() : null;
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String field(Map<String, Object> m, String k, int max) {
        Object v = m.get(k);
        if (v == null) return null;
        if (!(v instanceof String s) || s.length() > max || s.indexOf(0) >= 0) throw bad("字段不合法或过长 " + k);
        return s.isBlank() ? null : s.strip();
    }

    static String required(Map<String, Object> m, String k, int max) {
        var s = field(m, k, max);
        if (s == null) throw bad("缺少必填字段 " + k);
        return s;
    }

    static String id(Map<String, Object> m, String k) {
        return field(m, k, 128);
    }

    static long number(Map<String, Object> m, String k) {
        if (!(m.get(k) instanceof Number n) || n.longValue() < 0 || n.doubleValue() != n.longValue())
            throw bad("需要非负整数 " + k);
        return n.longValue();
    }

    static Set<String> ids(Map<String, Object> m, String k) {
        if (m.get(k) == null) return Set.of();
        if (!(m.get(k) instanceof Collection<?> c) || c.size() > 200) throw bad("成员列表无效");
        var r = new LinkedHashSet<String>();
        for (Object v : c) {
            if (!(v instanceof String s) || s.isBlank() || s.length() > 128) throw bad("成员无效");
            r.add(s);
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Map<String, Object> m, String k) {
        if (m.get(k) == null) return Map.of();
        if (!(m.get(k) instanceof Map<?, ?> v)) throw bad("需要对象 " + k);
        return (Map<String, Object>) v;
    }

    static Map<String, Object> fields(Object... pairs) {
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) if (pairs[i + 1] != null) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }
}
