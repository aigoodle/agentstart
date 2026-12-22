package io.aigoodle.organization;

import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** A deployment may supply a small trusted directory instead of the host directory SPIs. */
@ConfigurationProperties("spring-agent.organization")
public record OrganizationProperties(List<Member> members, List<Department> departments) {
    public OrganizationProperties {
        members = members == null ? List.of() : List.copyOf(members);
        departments = departments == null ? List.of() : List.copyOf(departments);
    }

    public record Member(
            String tenantId,
            String id,
            String name,
            String departmentId,
            Set<String> roleIds,
            String status,
            String tokenSha256) {}

    public record Department(String tenantId, String id, String name, String parentId, String leaderUserId) {}
}
