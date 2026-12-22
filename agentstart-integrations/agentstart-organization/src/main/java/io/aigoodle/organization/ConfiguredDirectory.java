package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.directory.*;
import java.util.*;
import java.util.stream.Collectors;

/** Only configuration is trusted. Nothing is learned from request headers or client profiles. */
final class ConfiguredDirectory {
    private ConfiguredDirectory() {}

    static final class Users implements UserDirectoryProvider {
        private final List<UserInfo> entries;

        Users(OrganizationProperties config, UserInfo demo) {
            entries = new ArrayList<>();
            if (config.members().isEmpty() && demo != null) entries.add(demo);
            for (var m : config.members()) {
                if (blank(m.id())
                        || blank(m.tenantId())
                        || findUser(m.tenantId(), m.id()).isPresent())
                    throw new IllegalStateException("Invalid or duplicate organization member");
                entries.add(new UserInfo(
                        m.id(),
                        m.tenantId(),
                        m.name(),
                        m.name(),
                        null,
                        null,
                        null,
                        null,
                        m.departmentId(),
                        blank(m.departmentId()) ? Set.of() : Set.of(m.departmentId()),
                        m.roleIds(),
                        blank(m.status()) ? "ACTIVE" : m.status()));
            }
        }

        public Optional<UserInfo> findUser(String tenant, String key) {
            return entries.stream()
                    .filter(u -> u.tenantId().equals(tenant) && u.id().equals(key))
                    .findFirst();
        }

        public Map<String, UserInfo> findUsers(String tenant, Collection<String> ids) {
            return entries.stream()
                    .filter(u -> u.tenantId().equals(tenant) && ids.contains(u.id()))
                    .collect(Collectors.toMap(UserInfo::id, u -> u));
        }

        public UserPage searchUsers(String tenant, UserQuery q) {
            return page(tenant, null, q);
        }

        private DepartmentDirectoryProvider departments;

        void setDepartments(DepartmentDirectoryProvider directory) {
            this.departments = directory;
        }

        public UserPage findUsersByDepartment(String tenant, Collection<String> ids, boolean descendants, UserQuery q) {
            Set<String> all = new HashSet<>(ids);
            if (descendants && departments != null)
                for (String id : ids) all.addAll(departments.descendantDepartmentIds(tenant, id));
            return page(tenant, all, q);
        }

        private UserPage page(String tenant, Set<String> departments, UserQuery q) {
            var result = entries.stream()
                    .filter(u -> active(u, tenant))
                    .filter(u -> departments == null || !Collections.disjoint(departments, u.departmentIds()))
                    .filter(u -> blank(q.keyword())
                            || (name(u) + " " + u.id())
                                    .toLowerCase(Locale.ROOT)
                                    .contains(q.keyword().toLowerCase(Locale.ROOT)))
                    .toList();
            return new UserPage(
                    result.stream()
                            .skip((long) (q.page() - 1) * q.size())
                            .limit(q.size())
                            .toList(),
                    result.size(),
                    q.page(),
                    q.size());
        }
    }

    static final class Departments implements DepartmentDirectoryProvider {
        private final List<OrganizationProperties.Department> entries;

        Departments(OrganizationProperties config) {
            entries = config.departments();
        }

        private DepartmentInfo info(OrganizationProperties.Department d) {
            return new DepartmentInfo(
                    d.id(),
                    d.tenantId(),
                    d.parentId(),
                    d.id(),
                    d.name(),
                    d.name(),
                    null,
                    null,
                    d.leaderUserId(),
                    "ACTIVE",
                    entries.stream()
                            .noneMatch(x -> x.tenantId().equals(d.tenantId()) && Objects.equals(x.parentId(), d.id())));
        }

        public Optional<DepartmentInfo> findDepartment(String tenant, String id) {
            return entries.stream()
                    .filter(d -> d.tenantId().equals(tenant) && d.id().equals(id))
                    .map(this::info)
                    .findFirst();
        }

        public Map<String, DepartmentInfo> findDepartments(String tenant, Collection<String> ids) {
            return entries.stream()
                    .filter(d -> d.tenantId().equals(tenant) && ids.contains(d.id()))
                    .map(this::info)
                    .collect(Collectors.toMap(DepartmentInfo::id, d -> d));
        }

        public List<DepartmentInfo> findChildren(String tenant, String parent) {
            return entries.stream()
                    .filter(d -> d.tenantId().equals(tenant)
                            && (blank(parent) ? blank(d.parentId()) : parent.equals(d.parentId())))
                    .map(this::info)
                    .toList();
        }

        public List<DepartmentInfo> findDescendants(String tenant, String parent) {
            var queue = new ArrayDeque<>(findChildren(tenant, parent));
            var seen = new HashSet<String>();
            seen.add(parent);
            var result = new ArrayList<DepartmentInfo>();
            while (!queue.isEmpty()) {
                var d = queue.removeFirst();
                if (seen.add(d.id())) {
                    result.add(d);
                    queue.addAll(findChildren(tenant, d.id()));
                }
            }
            return result;
        }
    }
}
