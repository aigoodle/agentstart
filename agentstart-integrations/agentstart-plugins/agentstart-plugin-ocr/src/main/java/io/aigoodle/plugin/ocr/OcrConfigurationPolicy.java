package io.aigoodle.plugin.ocr;

import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.connection.ConnectorConfigurationPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The deployment grants exact self-hosted endpoints. Other destinations require public HTTPS and authentication. */
public final class OcrConfigurationPolicy implements ConnectorConfigurationPolicy {
    private final Set<String> selfHosted;

    public OcrConfigurationPolicy(String endpoints) {
        selfHosted = Arrays.stream(endpoints.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public ConnectorKey key() {
        return new ConnectorKey("plugin", "vision.ocr");
    }

    @Override
    public Map<String, Object> publicConfiguration(Map<String, Object> config) {
        return Map.of("endpoint", endpoint(config).toString());
    }

    @Override
    public void validate(Map<String, Object> config, Map<String, Object> credentials) {
        URI uri = endpoint(config);
        if (!Set.of("token").containsAll(credentials.keySet()))
            throw new IllegalArgumentException("OCR 凭证仅支持 Bearer Token");
        Object value = credentials.get("token");
        if (value != null && (!(value instanceof String token) || !token.matches("[!-~]{1,4096}")))
            throw new IllegalArgumentException("OCR 令牌应为不带空格的原始令牌值");
        if (!selfHosted.contains(uri.toString()) && value == null)
            throw new IllegalArgumentException("云端 OCR 服务需要 Bearer Token");
    }

    private URI endpoint(Map<String, Object> config) {
        if (config.size() != 1 || !(config.get("endpoint") instanceof String value) || value.length() > 2048)
            throw new IllegalArgumentException("请配置 OCR 服务地址");
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("OCR 服务地址格式无效");
        }
        if (uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getFragment() != null
                || uri.getPort() > 65535
                || uri.getPort() == 0
                || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())))
            throw new IllegalArgumentException("OCR 地址须使用 HTTP(S)，不可包含账号、查询参数或片段");
        if (!selfHosted.contains(value) && !"https".equals(uri.getScheme()))
            throw new IllegalArgumentException("自管 HTTP 服务须在部署端允许，其余 OCR 服务须使用 HTTPS");
        return uri;
    }

    URI resolve(Map<String, Object> config, Map<String, Object> credentials) throws UnknownHostException {
        validate(config, credentials);
        URI uri = endpoint(config);
        if (!selfHosted.contains(uri.toString())) {
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                byte[] bytes = address.getAddress();
                if (address.isLoopbackAddress()
                        || address.isAnyLocalAddress()
                        || address.isSiteLocalAddress()
                        || address.isLinkLocalAddress()
                        || address.isMulticastAddress()
                        || (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc)
                        || (bytes.length == 4 && (bytes[0] == 0 || (bytes[0] == 100 && (bytes[1] & 0xc0) == 64))))
                    throw new IllegalArgumentException("内网 OCR 服务须在部署端明确允许");
            }
        }
        return uri;
    }
}
