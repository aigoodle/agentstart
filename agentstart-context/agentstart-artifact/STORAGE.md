# 文件存储与供应商 SPI

模块负责生成文件的转存、重试、元数据和授权访问。服务层不依赖某一家对象存储 SDK。

| Maven 模块 | 职责 | 厂商 SDK 依赖 |
| --- | --- | --- |
| `agentstart-artifact-spi` | 存储契约、供应商工厂接口、URL 工具 | 无，仅依赖 Spring Core |
| `agentstart-artifact` | 文件业务、入库、重试、授权与供应商路由 | 无；依赖 SPI，不依赖任何厂商模块 |
| `agentstart-artifact-minio` | MinIO 实现、配置、SPI 注册 | 仅 MinIO SDK |
| `agentstart-artifact-cos` | 腾讯 COS 实现、配置、SPI 注册 | 仅腾讯 COS SDK |

两个厂商模块只依赖 SPI，不依赖文件业务模块，也不互相依赖。各模块独立构建和发布为 JAR。
`agentstart-context` 作为 reactor 聚合全部模块，不代表应用会把全部子模块打包进去。

## 按需引入与打包

外部应用引入 `agentstart-artifact` 和需要的厂商模块，例如腾讯 COS：

```xml
<dependency>
    <groupId>io.aigoodle</groupId>
    <artifactId>agentstart-artifact</artifactId>
    <version>0.2.0-SNAPSHOT</version>
</dependency>
<dependency>
    <groupId>io.aigoodle</groupId>
    <artifactId>agentstart-artifact-cos</artifactId>
    <version>0.2.0-SNAPSHOT</version>
    <scope>runtime</scope>
</dependency>
```

`agentstart-server` 提供以下 Maven profiles：

```bash
# 默认 artifact-cos：运行包只包含 COS 实现和 COS SDK
mvn -pl agentstart-server -am package -DskipTests

# 显式选择 COS；启用其他服务器 profile 时可用此方式保证 COS 被选中
mvn -pl agentstart-server -am package -DskipTests -Partifact-cos

# 只打包 MinIO；运行时设置 ARTIFACT_STORAGE_PROVIDER=minio
mvn -pl agentstart-server -am package -DskipTests -Partifact-minio

# 同时保留两家：用于读取历史 MinIO 文件，同时向 COS 上传
mvn -pl agentstart-server -am package -DskipTests -Partifact-cos,artifact-minio
```

`artifact-cos` 是 `activeByDefault`，激活同一 POM 的其他 profile 会取消这个默认激活，必要时显式加上它。
服务器原有 MinIO 实机链路测试需要编译 MinIO，因此有一项 `test` scope 的 MinIO 模块依赖；它不进入默认 COS 运行包。
仅配置 `provider` 不会安装缺失的实现：运行时必须引入相应 JAR。历史文件要继续可读，也必须保留其厂商 JAR 与配置。

## 腾讯 COS 配置

服务器的 `agentstart-server/src/main/resources/application.yml` 已配置默认供应商为 `cos`。
直接使用本模块而未设置供应商时，默认仍为 `minio`，兼容已有应用。

```yaml
spring-agent:
  artifacts:
    provider: cos
    cos:
      secret-id: ${ARTIFACT_COS_SECRET_ID:}
      secret-key: ${ARTIFACT_COS_SECRET_KEY:}
      region: ${ARTIFACT_COS_REGION:ap-guangzhou}
      bucket: ${ARTIFACT_COS_BUCKET:agentstart-1250000000}
      public-base-url: ${ARTIFACT_COS_PUBLIC_BASE_URL:}
      direct-access: ${ARTIFACT_COS_DIRECT_ACCESS:true}
      connection-timeout-ms: 10000
      socket-timeout-ms: 180000
      max-connections: 128
      signed-url-expiry-seconds: 300
```

替换 SecretId、SecretKey、region 和 bucket。bucket 必须包含真实 APPID；示例桶名不能直接使用。
SDK 使用 HTTPS。桶需提前创建；此模块不会创建桶或修改桶权限。

`public-base-url` 可留空，默认生成
`https://<bucket>.cos.<region>.myqcloud.com/<object-key>`。
如使用自定义域名或 CDN，可填写 `https://files.example.com`，包含桶对应的路径前缀时也会保留。
COS 默认 `direct-access=true`，浏览器直接从对象存储加载图片、视频和下载内容，应用接口只鉴权并签发链接，不转发文件字节。配置 `public-base-url` 时使用该自定义源站域名签名；未配置则使用标准 COS 域名。SDK 上传和服务端分段读取继续走标准 COS 域名。显式设置 `direct-access=false` 可恢复应用内容代理。
直连只适用于已绑定 COS 的自定义源站根域名（例如 `https://as-cos.igoodidea.com`），不支持 URL 路径前缀；CDN 的独立鉴权不能直接用 COS 签名代替。
本地环境已设置 `ARTIFACT_STORAGE_PROVIDER=cos`、`ARTIFACT_COS_PUBLIC_BASE_URL=https://as-cos.igoodidea.com` 和 `ARTIFACT_COS_DIRECT_ACCESS=true`。
图片和视频共用转存队列，READY 时将该域名和对象路径组成完整 `object_url` 入库。
修改 `.env.local` 后，已运行的进程需要重新加载环境配置（通常需重启）；在配置生效前创建的记录不会自动更换域名。


私有桶中的完整对象 URL 表示文件位置，直接匿名访问仍需要桶权限。应用先校验租户和用户，再为前端预览、下载及模型输入签发临时链接；签名包含实际自定义域名的 Host，不通过替换已签名 URL 的域名实现。
节点输出、会话历史保留 artifactId 和数据库 `object_url` 完整对象地址，`imageUrl` / `videoUrl` / `files[].url` 均在 READY 后返回该地址；显示时统一客户端按当前用户的文件记录获取签名并按期刷新。历史应用引用继续兼容。完整 HTTP/HTTPS 地址原样交给浏览器，不拼接 `/chatapi` 或当前站点域名；只有相对的应用内容路径补网关前缀。未启用直连的供应商仍由应用内容接口代理。
腾讯官方参考：[对象访问 URL](https://cloud.tencent.com/document/product/436/57316)、[生成预签名 URL](https://cloud.tencent.cn/document/product/436/35217)。

## 数据库存储与升级

转存成功时，`generated_artifact` 在同一次更新中写入：

| 字段 | 内容 |
| --- | --- |
| storage_provider | `minio`、`cos` 或自定义供应商名称 |
| bucket / object_key | 实际存储桶和对象键 |
| object_url | 不带临时签名的完整 HTTP(S) URL，路径按 UTF-8 编码 |
| byte_size / status | 文件大小和 READY 状态 |

`source_url` 为生成服务的临时来源，成功转存后清空；它与 `object_url` 含义不同。
既有表由 `db/artifact-schema.sql` 中的幂等 ALTER 自动增加字段，旧记录默认标记为 `minio`。
历史已完成记录的 `object_url` 保持 NULL，不会自动搬迁或猜测历史访问域名。
若关闭 `spring-agent.artifacts.initialize-schema`，需在部署新版前自行执行上述脚本的两条 ALTER。
脚本与当前模块一致，适用于 PostgreSQL 和 H2。

切换供应商只影响新上传文件。读取旧文件按其持久化 `storage_provider` 路由，
因此仍需保留旧 MinIO 配置与存储数据。旧版本根包下的 `MinioArtifactObjectStore` 兼容入口迁入 `agentstart-artifact-minio`，直接使用该类的代码需显式依赖此模块。

## 后续接入阿里云 OSS 等供应商

1. 在独立包或扩展 JAR 实现 `ArtifactObjectStore`，上传结果返回桶、键、大小、供应商和完整 URL；实现分段读取与临时签名。
2. 实现 `ArtifactObjectStoreProvider`，`name()` 返回唯一标识，例如 `oss`，`create(Environment)` 从环境绑定自己的配置并创建客户端封装。阿里云专属配置应放在 OSS 模块，不修改公共配置。
3. 在扩展 JAR 中增加 `META-INF/services/io.aigoodle.artifact.spi.ArtifactObjectStoreProvider`，内容为工厂的完整类名。
4. 配置 `spring-agent.artifacts.provider=oss`。无需修改 `ArtifactService`。

也支持将工厂注册为 Spring Bean；同名 Bean 可以覆盖内置 SPI 工厂，便于注入额外供应商专属配置。
供应商实例按需创建并缓存，应用退出时统一关闭。阿里云 OSS 尚未实现，配置不存在的供应商会在启动时明确报错。

## 验证

```bash
mvn -o -pl agentstart-context/agentstart-artifact,agentstart-context/agentstart-artifact-cos,agentstart-context/agentstart-artifact-minio -am clean test -DfailIfNoTests=false
```

测试覆盖无 SDK 的核心 classpath、厂商模块各自的 SPI 发现与 SDK 隔离、配置绑定、历史供应商路由、COS 上传元数据、完整 URL 入库、Range 读取、短期签名和旧表升级。
COS SDK 调用使用替身，不需要云账号；真实 COS 上传需填写上述配置后联调。
已有 MinIO 实机测试通过 `ARTIFACT_TEST_MINIO_ENDPOINT`、`ARTIFACT_TEST_MINIO_ACCESS_KEY` 和 `ARTIFACT_TEST_MINIO_SECRET_KEY` 启用。

## 与 idea-data-cos 的复用取舍

参考模块的 Maven 拆分方式适合当前项目，但暂不直接依赖它的 JAR：

- `idea-data-cos` 传递依赖 `idea-data-file` 和 `idea-core`；`idea-core` 又引入 MyBatis Starter、数据库实体相关能力等，超出当前存储适配器的职责。
- 原 `FileSystemService` 契约没有当前需要的 Range 读取及带下载响应头的签名方法，部分方法固定读取配置中的 bucket，仍需扩展才能支撑历史桶路由。
- 当前项目已有文件业务表与生命周期，直接引入原文件实体和配置体系会形成两套契约。

当前复用设计与 SDK 用法，保留精简的独立 COS 适配模块。将来若将旧模块拆出只依赖 SDK 的底层 COS 库，可在本 SPI 之下共用该库。

## 生图、文生视频与前端访问

创作工作室的生图通过现有 `text2image` 应用，文生视频通过现有 `text2video` 应用。
两者都要求应用返回 READY 的 ArtifactFile，未转存或仅返回模型供应商临时 URL 不会被标记为生成成功。
视频结果、编辑器恢复后的预览和下载均使用统一 ArtifactVideo / ArtifactDownload 组件；其他尚未接入的创作场景仍按原有演示行为展示。
后端 `/artifacts/{id}/url` 在授权后返回自定义域名签名，前端不为完整 HTTP(S) URL 拼接网关前缀。
模型输入引用由同一个存储实现签名到自定义域名。数据库的 object_url 不带临时签名，会话仍保存可刷新的文件 ID。

### 对象路径

统一业务层分配 `artifacts/<appCode>/<yyyy-MM-dd>/<UUID>.<扩展名>`，厂商实现只接收该对象键。日期使用登记时间的 Asia/Shanghai 日期；应用编码由宿主根据运行应用 ID 解析，不使用插件 ID。数据库保存应用编码及对象键，重试不重新命名；历史已存对象继续按原键读取。独立文件登记接口可传 `appId`，没有关联应用或应用未配置编码时进入 `artifacts/unassigned` 目录。

### 公开图片（按对象授权）

设置 `ARTIFACT_COS_PUBLIC_READ_IMAGES=true` 后，仅对新上传 `image/*` 对象设置 PublicRead，并由 SPI 返回无签名直链。历史图片需要补充对象 ACL。桶写入和列举权限不变，视频、文档不受此选项影响。平台内部按文件 ID 引用仍需 tenant / owner 校验；普通模型历史只保留简短说明和文件 ID。

### 雪花 ID 与升级

文件和生成回执的新主键由 MyBatis-Plus `IdWorker.getIdStr()` 生成，`dedup_key` 保留原 SHA-256 幂等身份并有唯一索引。应用启动时幂等升级旧表；关闭自动初始化时，先执行最新 `db/artifact-schema.sql` 再启动服务。旧文件 ID 不改写，前后端同时接受数字字符串与旧 64 位哈希。JSON 中不要把雪花 ID 转成 Number。
