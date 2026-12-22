package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.context.*;
import io.aigoodle.common.directory.*;
import java.util.*;

public class OrganizationDirectory {
    private final UserDirectoryProvider users;
    private final DepartmentDirectoryProvider departments;

    public OrganizationDirectory(UserDirectoryProvider users, DepartmentDirectoryProvider departments) {
        this.users = users;
        this.departments = departments;
    }

    public UserInfo require(String tenant, String user) {
        return member(tenant, user).orElseThrow(OrganizationSupport::denied);
    }

    Optional<UserInfo> member(String tenant, String user) {
        if (blank(user) || blank(tenant)) return Optional.empty();
        return users.findUser(tenant, user).filter(u -> active(u, tenant) && user.equals(u.id()));
    }

    public CurrentUser caller() {
        var u = principal();
        require(u.getTenantId(), u.getUserId());
        return u;
    }

    public CurrentUser executionUser(String tenant, String user) {
        var m = require(tenant, user);
        return CurrentUser.builder()
                .tenantId(tenant)
                .userId(user)
                .username(m.username())
                .roleIds(m.roleIds())
                .roles(Set.of())
                .departmentId(m.primaryDepartmentId())
                .departmentIds(m.departmentIds())
                .principalType(PrincipalType.USER)
                .build();
    }

    Map<String, String> labels(String tenant, Collection<String> ids) {
        var keys = ids.stream().filter(id -> !blank(id)).distinct().toList();
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < keys.size(); i += 200) {
            var page = keys.subList(i, Math.min(keys.size(), i + 200));
            var members = users.findUsers(tenant, page);
            for (var key : page) {
                var member = members.get(key);
                result.put(key, active(member, tenant) && key.equals(member.id()) ? name(member) : "已停用成员");
            }
        }
        return result;
    }

    public String label(String tenant, String user) {
        if (blank(user)) return null;
        return member(tenant, user).map(OrganizationSupport::name).orElse("已停用成员");
    }

    public String leader(String tenant, String user) {
        return departmentLeader(
                tenant, member(tenant, user).map(UserInfo::primaryDepartmentId).orElse(null));
    }

    String departmentLeader(String tenant, String dept) {
        if (blank(dept)) return null;
        return departments
                .findDepartment(tenant, dept)
                .filter(d -> tenant.equals(d.tenantId())
                        && dept.equals(d.id())
                        && d.status() != null
                        && Set.of("ACTIVE", "ENABLED", "NORMAL", "1")
                                .contains(d.status().toUpperCase(Locale.ROOT)))
                .map(DepartmentInfo::leaderUserId)
                .filter(id -> member(tenant, id).isPresent())
                .orElse(null);
    }

    public Map<String, Object> view(UserInfo u) {
        return fields(
                "id",
                u.id(),
                "tenantId",
                u.tenantId(),
                "displayName",
                name(u),
                "avatarUrl",
                u.avatarUrl(),
                "primaryDepartmentId",
                u.primaryDepartmentId(),
                "departmentIds",
                u.departmentIds(),
                "roleIds",
                u.roleIds(),
                "status",
                u.status());
    }

    public Map<String, Object> search(String tenant, String keyword, String departmentId, int page, int size) {
        var q = new UserQuery(keyword, null, page, size);
        var result = blank(departmentId)
                ? users.searchUsers(tenant, q)
                : users.findUsersByDepartment(tenant, List.of(departmentId), true, q);
        return fields(
                "items",
                result.items().stream()
                        .filter(u -> active(u, tenant))
                        .map(this::view)
                        .toList(),
                "total",
                result.total(),
                "page",
                page,
                "size",
                size);
    }

    public List<DepartmentInfo> departments(String tenant, String parent) {
        return departments.findChildren(tenant, parent).stream()
                .filter(d -> tenant.equals(d.tenantId()))
                .toList();
    }
}
