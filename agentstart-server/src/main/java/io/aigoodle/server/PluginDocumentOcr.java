package io.aigoodle.server;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.knowledge.reader.DocumentOcr;
import java.util.Base64;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Internal image bytes never enter workflow arguments or persisted rule configuration. */
@Component
final class PluginDocumentOcr implements DocumentOcr {
    private final ObjectProvider<ConnectorExecutionGateway> gateways;

    PluginDocumentOcr(ObjectProvider<ConnectorExecutionGateway> gateways) {
        this.gateways = gateways;
    }

    @Override
    public String recognize(String tenantId, String userId, String executionId, byte[] image, String mimeType) {
        var gateway = gateways.getIfAvailable();
        if (gateway == null) throw new PlatformException("ocr_unavailable", "未启用 OCR 插件执行服务。", null);
        var context = new ConnectorExecutionContext(
                executionId, tenantId, userId, null, null, null, null, Map.of("surface", "knowledge-ocr"));
        var request = new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "vision.ocr"),
                "recognize",
                null,
                null,
                Map.of("imageBase64", Base64.getEncoder().encodeToString(image), "mimeType", mimeType),
                context);
        var result = gateway.execute(request);
        if (!result.success()
                || !(result.data() instanceof Map<?, ?> data)
                || !(data.get("text") instanceof String text)) {
            String code = result.error() == null
                    ? "ocr_invalid_response"
                    : result.error().code();
            throw new PlatformException(code, "OCR 调用失败，请检查插件默认连接及服务配置（" + code + "）。", null);
        }
        return text;
    }
}
