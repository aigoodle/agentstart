package io.aigoodle.server.codex;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.aigoodle.plugin.codex.CodexJobs.Problem;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.springframework.core.ResolvableType;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.http.codec.multipart.PartEventHttpMessageReader;
import org.springframework.http.server.reactive.ServerHttpRequest;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Per-route readers apply request limits before aggregation and never change the host's codecs. */
final class CodexRequests {
    private static final int MAX_JSON = 256 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, config -> {
                config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
            })
            .build();

    private final PartEventHttpMessageReader parts = new PartEventHttpMessageReader();
    private final int maxBytes;

    CodexRequests(int maxBytes) {
        this.maxBytes = maxBytes;
        parts.setMaxInMemorySize(1024);
        parts.setMaxParts(3);
        parts.setMaxPartSize(Math.max(1024, maxBytes));
    }

    <T> Mono<T> json(ServerHttpRequest request, Class<T> type) {
        requireType(request, MediaType.APPLICATION_JSON);
        return read(request.getBody(), MAX_JSON).map(bytes -> {
            try {
                var root = JSON.readTree(bytes);
                if (root == null || !root.isObject()) throw malformed();
                for (var value : root) {
                    if (value.isNull()) throw malformed();
                    if (value.isArray()) {
                        for (var item : value) if (!item.isTextual()) throw malformed();
                    }
                }
                return JSON.treeToValue(root, type);
            } catch (IOException invalid) {
                throw malformed();
            }
        });
    }

    record Form(String slot, String sha256, byte[] bytes) {}

    Mono<Form> multipart(ServerHttpRequest request) {
        requireType(request, MediaType.MULTIPART_FORM_DATA);
        // Keep only the file bytes. Bound metadata separately, regardless of order or Content-Length.
        return Mono.defer(() -> {
            var fields = new HashMap<String, String>();
            Flux<DataBuffer> file = parts.read(ResolvableType.forClass(PartEvent.class), request, Map.of())
                    .handle((event, sink) -> {
                        String name = event.headers().getContentDisposition().getName();
                        if (event instanceof FilePartEvent && "file".equals(name)) {
                            sink.next(event.content());
                            return;
                        }
                        DataBufferUtils.release(event.content());
                        if (!(event instanceof FormPartEvent field)
                                || !("slot".equals(name) || "sha256".equals(name))
                                || fields.putIfAbsent(name, field.value()) != null) {
                            throw malformed();
                        }
                    });
            return read(file, maxBytes)
                    .onErrorMap(IllegalArgumentException.class, invalid -> malformed())
                    .map(bytes -> {
                        if (fields.size() != 2) throw malformed();
                        return new Form(fields.get("slot"), fields.get("sha256"), bytes);
                    });
        });
    }

    private static Mono<byte[]> read(Flux<DataBuffer> source, int limit) {
        return DataBufferUtils.join(source, limit)
                .switchIfEmpty(Mono.error(CodexRequests::malformed))
                .map(buffer -> {
                    try {
                        int length = buffer.readableByteCount();
                        if (length > limit) throw new DataBufferLimitException("Body too large");
                        if (length == 0) throw malformed();
                        byte[] bytes = new byte[length];
                        buffer.read(bytes);
                        return bytes;
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                });
    }

    private static void requireType(ServerHttpRequest request, MediaType expected) {
        if (!expected.includes(request.getHeaders().getContentType())) {
            throw new Problem(415, "unsupported_media_type", "请求类型不支持");
        }
    }

    private static Problem malformed() {
        return new Problem(400, "invalid_request", "请求格式无效");
    }
}
