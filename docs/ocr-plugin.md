# OCR 文字识别插件

`vision.ocr` 提供 `recognize` 动作。知识库、工作流与插件试运行共用租户连接。插件将图片发送给外部 HTTP 服务，AgentStart 不内置 OCR 模型。接入前先确认图片可交给该服务处理，核对服务的费用与数据保留策略。

## 接入自管或云服务

1. 在 AgentStart 后端可访问的位置部署符合下方协议的 OCR 服务，或准备兼容该协议的云端接口。若厂商要求不同的请求结构、签名或响应格式，需在服务侧提供协议适配。
2. 在 **插件管理** 找到 **OCR 文字识别**，点击 **立即配置**。填入连接名称和完整的 POST 地址。已有连接时通过 **新增配置** 添加另一套服务。
3. 云端地址请使用公网 HTTPS，如 `https://ocr.example.org/v1/recognize`。单独填写原始 Bearer Token，省略 `Bearer ` 前缀。地址禁止携带用户名、密码、查询参数和片段。插件不跟随重定向。
4. 如果只有一条可用连接，系统自动使用它。有多条时，在要使用的连接旁点击 **设为默认**。每个租户每个插件只有一个显式默认连接。增加第二条连接前可先把原连接设为默认。多个可用连接没有默认时，调用会报 `plugin_default_connection_ambiguous`。
5. 点击 **编辑 → 验证已保存配置** 检查配置和凭证是否可读取。用 **试运行** 和自己的图片成果 ID 验证实际识别，试运行会向所选服务发送图片，可能产生费用。

自管服务默认允许 `http://127.0.0.1:8866/ocr`，可以不填令牌。这里的回环地址指运行 AgentStart 后端的主机或容器。其他自管地址需由部署方在后端配置完整白名单并重启，多个地址用英文逗号分隔。显式设置会替换默认列表。跨主机传输建议使用 HTTPS。

```yaml
spring-agent:
  plugin:
    ocr:
      allowed-endpoints: "http://127.0.0.1:8866/ocr,https://ocr.internal.example/recognize"
```

白名单只填受信任的自管接口，按完整地址匹配。内网地址和明文 HTTP 都需要显式允许，名单外的公网 HTTPS 必须有令牌。更换服务地址时，原令牌不会自动转发。保持地址不变且令牌留空时沿用已保存的令牌。令牌保存在加密凭证中，编辑页面只回填服务地址。

## 工作流与插件试运行

在工作流中选择 **OCR 文字识别**，把上游的图片成果 ID 传给 `artifactId`。图片必须属于当前租户及调用用户，状态为 `READY`，格式为 PNG 或 JPEG，大小不超过 10 MiB。直接试运行的请求路径相对当前 API 根地址，使用正常登录凭证。将示例值替换为实际的图片成果 ID。

```http
POST /connectors/plugin/vision.ocr/actions/recognize/execute
Content-Type: application/json

{"artifactId":"123456789"}
```

公开动作只接受 `artifactId`。不要在工作流、试运行参数或文档规则中传入图片 URL、接口地址、Token 或 Base64。工作流可引用返回的 `text` 和 `blocks`，无文字块时 `blocks` 为空数组。

## 知识库导入

在导入的分段规则中勾选 **对扫描页使用默认 OCR 插件（可能计费）**，对应 `ocrEnabled: true`，默认关闭。预览仅读取原始文字层，不发起 OCR。正式导入时，PNG、JPEG 直接识别，PDF 只将没有文字层的页渲染为图片。单次最多处理 20 个需识别的页面，超限请拆分文件。插件逐张返回文字，知识库按原页序合并后分段和索引。

导入默认同步处理。开启 `spring-agent.knowledge.async.enabled=true` 后，后台任务使用提交人的租户和用户标识逐页识别。任务在每个成功页后保存进度，OCR 失败时等待手动重试。同一文档重试会跳过已保存的页。重新嵌入只读取分段。新建导入或请求超时后重试未落库的页面可能再次计费。

如果多页文件处理期间修改了默认连接，后续调用会按当前配置选择服务。建议等在途任务结束再切换供应商。

## OCR 服务端协议

AgentStart 向连接中的地址发送 `POST`，请求类型为 `application/json`，配置令牌时附加 `Authorization: Bearer <token>`。以下结构仅用于服务端之间的请求。图片为标准 Base64，不含 Data URL 前缀，`mimeType` 为 `image/png` 或 `image/jpeg`。

```json
{
  "imageBase64": "<图片字节编码后的 Base64>",
  "mimeType": "image/png"
}
```

成功返回 HTTP 2xx 和 JSON 对象，`text` 为必填字符串。可省略 `blocks`。每个文字块必须含 `text`，可带 0 到 1 的 `confidence` 和四个非负数构成的 `bbox`，顺序为左上角横坐标、纵坐标、宽、高。

```json
{
  "text": "合同编号 A123",
  "blocks": [
    {"text":"合同编号 A123","confidence":0.98,"bbox":[20,30,180,28]}
  ]
}
```

单次响应上限 2 MiB，最多 10,000 个文字块。连接超时为 5 秒，读取超时为 45 秒。插件仅返回已定义的识别字段，服务端应避免在返回值中回显请求、令牌和调试信息。

| 错误码 | 排查方向 |
| --- | --- |
| `plugin_configuration_invalid` | 检查当前租户是否已保存 OCR 服务连接 |
| `ocr_invalid_configuration` | 检查令牌、服务地址与部署端白名单 |
| `ocr_invalid_image` | 核对成果归属、存储状态、图片格式与大小 |
| `ocr_service_unavailable` | 检查后端到 OCR 服务的网络、证书和超时 |
| `ocr_service_error` | 检查 OCR 服务的鉴权、配额和 HTTP 状态 |
| `ocr_invalid_response` | 对照协议检查响应字段、大小和敏感信息回显 |
