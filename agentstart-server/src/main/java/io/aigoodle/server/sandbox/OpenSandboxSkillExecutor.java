package io.aigoodle.server.sandbox;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.skill.service.SkillSandbox;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** 每次执行独占一个临时沙箱，控制面密钥绝不进入执行面。 */
@Component
@ConditionalOnProperty(prefix = "spring-agent.skill.opensandbox", name = "enabled", havingValue = "true")
final class OpenSandboxSkillExecutor implements SkillSandbox {
    private static final String LAUNCHER =
            """
            import base64, io, sys
            decode = lambda value: base64.b64decode(value).decode('utf-8')
            sys.stdin = io.StringIO(decode(sys.argv[2]))
            source = decode(sys.argv[1])
            sys.argv = ['scripts/main.py']
            exec(compile(source, sys.argv[0], 'exec'), {'__name__':'__main__', '__file__':sys.argv[0]})
            """;
    private final Semaphore slots = new Semaphore(4);
    private final WebClient client = WebClient.create();
    private final String lifecycle;
    private final URI ingress;
    private final String key;
    private final String image;

    OpenSandboxSkillExecutor(
            @Value("${spring-agent.skill.opensandbox.origin}") URI origin,
            @Value("${spring-agent.skill.opensandbox.ingress}") URI ingress,
            @Value("${spring-agent.skill.opensandbox.api-key}") String key,
            @Value("${spring-agent.skill.opensandbox.image}") String image,
            @Value("${spring-agent.demo.enabled:true}") boolean demo) {
        if (demo) throw new IllegalStateException("启用沙箱前必须关闭演示身份并接入可信认证");
        validateOrigin(origin);
        validateOrigin(ingress);
        if (key.isBlank() || image.isBlank()) throw new IllegalArgumentException("需要设置沙箱密钥与镜像");
        this.lifecycle = origin.resolve("/v1/sandboxes").toString();
        this.ingress = ingress;
        this.key = key;
        this.image = image;
    }

    private static void validateOrigin(URI origin) {
        if (origin.getHost() == null
                || origin.getUserInfo() != null
                || origin.getQuery() != null
                || origin.getFragment() != null
                || !Set.of("", "/").contains(origin.getPath())
                || !("https".equals(origin.getScheme())
                        || ("http".equals(origin.getScheme())
                                && Set.of("127.0.0.1", "localhost").contains(origin.getHost()))))
            throw new IllegalArgumentException("请使用 HTTPS 沙箱服务地址，不含路径或凭证");
    }

    @Override
    public Result execute(String script, String stdin) {
        if (!slots.tryAcquire()) throw failure("沙箱繁忙，请稍后重试");
        String path = null;
        try {
            var request = Map.of(
                    "image", Map.of("uri", image),
                    "entrypoint", List.of("tail", "-f", "/dev/null"),
                    "timeout", 90,
                    "resourceLimits", Map.of("cpu", "500m", "memory", "256Mi"),
                    "networkPolicy", Map.of("defaultAction", "deny", "egress", List.of()));
            String id = control(HttpMethod.POST, "", request).path("id").asText();
            if (!id.matches("[a-zA-Z0-9_-]{1,128}")) throw failure("沙箱没有返回有效标识");
            path = "/" + id;
            awaitReady(path);
            verifyEgress(path);
            return run(control(HttpMethod.GET, path + "/endpoints/44772", null), script, stdin);
        } catch (PlatformException failure) {
            throw failure;
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw failure("沙箱请求失败、响应超限或超时");
        } finally {
            try {
                if (path != null) control(HttpMethod.DELETE, path, null);
            } catch (RuntimeException cleanupFailure) {
                LoggerFactory.getLogger(getClass()).warn("沙箱 {} 回收失败，等待 TTL 到期", path);
            } finally {
                slots.release();
            }
        }
    }

    private void awaitReady(String path) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (System.nanoTime() < deadline) {
            String phase = control(HttpMethod.GET, path, null)
                    .path("status")
                    .path("state")
                    .asText();
            if ("Running".equals(phase)) return;
            if (!"Pending".equals(phase)) throw failure("沙箱未正常启动");
            Thread.sleep(500);
        }
        throw failure("沙箱启动超时");
    }

    private void verifyEgress(String path) {
        var state = control(HttpMethod.GET, path + "/networkpolicy", null);
        var policy = state.path("policy");
        var egress = policy.path("egress");
        if (!"deny".equals(policy.path("defaultAction").asText())
                || !(egress.isArray() && egress.isEmpty())
                || !"ok".equals(state.path("status").asText())
                || !"deny_all".equals(state.path("mode").asText())
                || !"dns+nft".equals(state.path("enforcementMode").asText())) throw failure("无法确认沙箱已禁止外网访问，已取消执行");
    }

    private Result run(JsonNode endpoint, String script, String stdin) {
        String address = endpoint.path("endpoint").asText();
        URI base = URI.create(address.contains("://") ? address : ingress.getScheme() + "://" + address);
        // 只信任运维指定的网关，不跟随返回地址跨域，也不复制任意响应头。
        if (!ingress.getScheme().equals(base.getScheme())
                || !ingress.getRawAuthority().equals(base.getRawAuthority())
                || base.getRawQuery() != null
                || base.getRawFragment() != null
                || !base.normalize().equals(base)) throw failure("执行端点不在受信任的沙箱网关内");
        String url = base.toString().replaceAll("/+$", "") + "/command";
        var command = client.post().uri(URI.create(url)).accept(MediaType.TEXT_EVENT_STREAM);
        endpoint.path("headers").fields().forEachRemaining(header -> {
            if (header.getKey().equalsIgnoreCase("X-EXECD-ACCESS-TOKEN")
                    || header.getKey().equalsIgnoreCase("OpenSandbox-Ingress-To"))
                command.header(header.getKey(), header.getValue().asText());
        });
        var argv = List.of("python3", "-I", "-B", "-c", LAUNCHER, encoded(script), encoded(stdin));
        var body = Map.of("argv", argv, "timeout", 10000, "uid", 65534, "gid", 65534, "background", false);
        return ExecutionStream.parse(send(command, body, 15));
    }

    private static String encoded(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(UTF_8));
    }

    private JsonNode control(HttpMethod method, String path, Object body) {
        var request = client.method(method).uri(URI.create(lifecycle + path)).header("OPEN-SANDBOX-API-KEY", key);
        String response = send(request, body, 8);
        return response.isBlank() ? JsonUtils.mapper().createObjectNode() : JsonUtils.readTree(response);
    }

    private String send(WebClient.RequestBodySpec request, Object body, int seconds) {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(JsonUtils.toJson(body));
        return request.exchangeToMono(response -> {
                    if (!response.statusCode().is2xxSuccessful()) return Mono.<String>error(failure("沙箱服务拒绝请求"));
                    return DataBufferUtils.join(
                                    response.bodyToFlux(org.springframework.core.io.buffer.DataBuffer.class), 65536)
                            .map(buffer -> {
                                try {
                                    return buffer.toString(UTF_8);
                                } finally {
                                    DataBufferUtils.release(buffer);
                                }
                            })
                            .defaultIfEmpty("");
                })
                .block(Duration.ofSeconds(seconds));
    }

    private static PlatformException failure(String message) {
        return new PlatformException("skill_sandbox_failed", message, null);
    }
}
