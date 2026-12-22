package io.aigoodle.server.config;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.organization.OrganizationDirectory;
import io.aigoodle.organization.OrganizationProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/** Optional, organization-only bearer mapping for standalone installations without host SSO. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 21)
@ConditionalOnProperty(prefix = "spring-agent.organization", name = "local-auth", havingValue = "true")
public class OrganizationMemberWebFilter implements WebFilter {
    private final Map<String, OrganizationProperties.Member> credentials = new HashMap<>();
    private final String prefix;
    private final OrganizationDirectory directory;

    public OrganizationMemberWebFilter(
            OrganizationProperties config,
            OrganizationDirectory directory,
            @Value("${spring-agent.web.base-path:/agent-start}") String base,
            @Value("${spring-agent.demo.enabled:true}") boolean demo) {
        if (demo)
            throw new IllegalStateException(
                    "Disable spring-agent.demo.enabled before enabling organization local authentication");
        this.prefix = base.replaceAll("/+$", "") + "/organization/";
        this.directory = directory;
        for (var member : config.members()) {
            String hash = member.tokenSha256();
            if (hash == null || hash.isBlank()) continue;
            if (!hash.matches("[a-f0-9]{64}") || credentials.putIfAbsent(hash, member) != null)
                throw new IllegalStateException("Invalid or duplicate organization token hash");
        }
        if (credentials.isEmpty())
            throw new IllegalStateException(
                    "Organization local authentication needs at least one configured member token");
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!exchange.getRequest().getPath().pathWithinApplication().value().startsWith(prefix))
            return chain.filter(exchange);
        String header = exchange.getRequest().getHeaders().getFirst("Authorization");
        OrganizationProperties.Member user = null;
        if (header != null && header.startsWith("Bearer ") && header.length() >= 39) {
            try {
                var digest = MessageDigest.getInstance("SHA-256")
                        .digest(header.substring(7).getBytes(StandardCharsets.UTF_8));
                user = credentials.get(HexFormat.of().formatHex(digest));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        if (user == null) {
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }
        var identity = directory.executionUser(user.tenantId(), user.id());
        return chain.filter(exchange).contextWrite(ctx -> ctx.put(UserContextHolder.CONTEXT_KEY, identity));
    }
}
