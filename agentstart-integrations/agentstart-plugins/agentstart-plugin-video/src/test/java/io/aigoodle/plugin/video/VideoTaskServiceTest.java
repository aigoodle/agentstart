package io.aigoodle.plugin.video;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.aigoodle.common.crypto.AesGcmTextEncryptor;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.CredentialCodec;
import io.aigoodle.model.video.*;
import io.aigoodle.plugin.*;
import io.aigoodle.plugin.video.entity.VideoTaskEntity;
import io.aigoodle.plugin.video.mapper.VideoTaskMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class VideoTaskServiceTest {
    VideoTaskStore store;
    VideoModelService models;
    VideoModel video;
    VideoTaskService service;
    CredentialCodec codec;
    VideoTaskMapper mapper;
    DataSourceTransactionManager transactionManager;
    DriverManagerDataSource source;
    ModelEndpoint endpoint;

    PluginContext context(String tenant, String execution) {
        return new PluginContext(
                new ConnectorExecutionContext(execution, tenant, "user", null, null, null, null, Map.of()),
                Map.of(),
                Map.of(),
                (name, args) -> null);
    }

    PluginInvocation input(Map<String, Object> parameters) {
        return new PluginInvocation(
                "generate",
                Map.of("model", Map.of("modelId", "configured"), "prompt", "A bird flying", "parameters", parameters));
    }

    @BeforeEach
    void setup() throws Exception {
        source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/plugin-video-schema.sql")).execute(source);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(VideoTaskMapper.class);
        mapper = new SqlSessionTemplate(sessions).getMapper(VideoTaskMapper.class);
        transactionManager = new DataSourceTransactionManager(source);
        store = new VideoTaskStore(mapper, transactionManager);
        models = mock(VideoModelService.class);
        video = mock(VideoModel.class);
        codec = new CredentialCodec(new AesGcmTextEncryptor("video-test-secret"));
        service = new VideoTaskService(store, models, codec);
        endpoint = ModelEndpoint.builder()
                .id("configured")
                .tenantId("tenant")
                .providerName("video-test")
                .modelName("video-v1")
                .modelType(ModelType.VIDEO)
                .apiKey("must-remain-secret")
                .build();
        when(models.resolve(eq("tenant"), anyMap())).thenReturn(endpoint);
        when(models.create(any())).thenReturn(video);
        when(video.maxPromptLength()).thenReturn(10000);
        when(video.parameterSchema())
                .thenReturn(Map.of(
                        "type",
                        "object",
                        "additionalProperties",
                        false,
                        "properties",
                        Map.of("duration", Map.of("type", "integer", "minimum", 2, "maximum", 12))));
        when(video.submit(any())).thenReturn("vendor-task");
        when(video.query(any()))
                .thenReturn(new VideoResult(
                        VideoResult.Status.SUCCEEDED, "https://media.example/video.mp4", null, Map.of()));
    }

    @AfterEach
    void close() {
        service.close();
    }

    private void pollTask(VideoTaskService worker, PluginTask task) {
        int attempts = store.get("tenant", task.id()).attempts();
        mapper.update(
                null,
                new LambdaUpdateWrapper<VideoTaskEntity>()
                        .eq(VideoTaskEntity::getId, task.id())
                        .set(
                                VideoTaskEntity::getNextPollAt,
                                java.time.Instant.now().minusSeconds(1)));
        worker.recover();
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(5))
                .until(() -> store.get("tenant", task.id()).attempts() > attempts);
    }

    @Test
    void starterScansMapperAndInitializesSchemaIdempotently() {
        var runner = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        VideoPluginAutoConfiguration.class,
                        com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration.class,
                        org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
                                .class))
                .withBean(javax.sql.DataSource.class, () -> source)
                .withBean(VideoModelService.class, () -> models)
                .withBean(CredentialCodec.class, () -> codec);
        for (int i = 0; i < 2; i++)
            runner.run(context -> {
                assertNull(context.getStartupFailure());
                assertNotNull(context.getBean(VideoTaskMapper.class));
                assertNotNull(context.getBean(VideoGenerationPlugin.class));
            });
    }

    @Test
    void dueQueryMapsEntitiesAndExpiresUncertainSubmissions() {
        store.reserve("ready", "key-ready", "tenant", "owner", "hash", "cipher");
        store.accepted("tenant", "ready", "vendor");
        store.reserve("stale", "key-stale", "tenant", "owner", "hash", "cipher");
        mapper.update(
                null,
                new LambdaUpdateWrapper<VideoTaskEntity>()
                        .in(VideoTaskEntity::getId, "ready", "stale")
                        .set(
                                VideoTaskEntity::getNextPollAt,
                                java.time.Instant.now().minusSeconds(1)));
        var due = store.due(1);
        assertEquals(1, due.size());
        assertEquals("ready", due.getFirst().id());
        assertEquals("tenant", due.getFirst().tenant());
        assertEquals("vendor", due.getFirst().vendorId());
        assertEquals("UNKNOWN", store.get("tenant", "stale").status());
    }

    @Test
    void keepsGatewayFailureTraceAcrossRestartAndDoesNotLogPromptOrTokens() {
        var ctx = new PluginContext(new ConnectorExecutionContext("run:node", "tenant", "user", null, null,
                "run-abc", "CONNECTOR_video", Map.of()), Map.of(), Map.of(), (n, a) -> null);
        var local = mock(GatewayVideoModel.class);
        when(models.create(any())).thenReturn(local);
        when(local.maxPromptLength()).thenReturn(4000);
        when(local.parameterSchema()).thenReturn(Map.of("type", "object"));
        when(local.submit(any(), anyString())).thenReturn("video_abc");
        when(local.query("video_abc")).thenReturn(new VideoResult(VideoResult.Status.FAILED,
                null, "video_gpu_out_of_memory", Map.of(),
                new VideoResult.Diagnostic("model_start", Map.of("free_mib", 104, "requested_mib", 54))));
        service.setArtifacts(mock(io.aigoodle.artifact.ArtifactService.class));
        var invocation = new PluginInvocation("generate", Map.of("model", Map.of("modelId", "configured"),
                "prompt", "private-prompt https://sample.invalid/face?key=secret-value"));
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(VideoTaskService.class);
        var sink = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>() {
            @Override protected void append(ch.qos.logback.classic.spi.ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        sink.list = new java.util.concurrent.CopyOnWriteArrayList<>();
        sink.start();
        logger.addAppender(sink);
        try (var restarted = new VideoTaskService(store, models, codec)) {
            PluginTask task;
            try (var ignored = org.slf4j.MDC.putCloseable("agentTraceId", "trace-xyz")) {
                task = service.submit(invocation, ctx).task();
            }
            pollTask(restarted, task);
            var saved = store.get("tenant", task.id());
            assertEquals("video_gpu_out_of_memory", saved.error());
            assertEquals(104, JsonUtils.parse(saved.result(), VideoResult.class).diagnostic().metrics().get("free_mib"));
            var error = restarted.query(task, ctx).result().error();
            assertEquals("video_gpu_out_of_memory", error.code());
            assertTrue(error.message().contains("显存不足"));
            assertTrue(error.message().contains(task.id()));
            org.awaitility.Awaitility.await().until(() -> sink.list.stream()
                    .anyMatch(event -> event.getFormattedMessage().contains("status=FAILED")));
            var terminal = sink.list.stream().filter(event -> event.getFormattedMessage().contains("status=FAILED"))
                    .findFirst().orElseThrow();
            assertEquals("trace-xyz", terminal.getMDCPropertyMap().get("agentTraceId"));
            assertEquals("run-abc", terminal.getMDCPropertyMap().get("workflowRunId"));
            assertEquals("CONNECTOR_video", terminal.getMDCPropertyMap().get("agentNodeId"));
            String text = sink.list.stream().map(e -> e.getFormattedMessage()).collect(java.util.stream.Collectors.joining());
            for (String expected : List.of(task.id(), "video_abc", "prompt_url_without_frame", "model_start", "free_mib=104"))
                assertTrue(text.contains(expected), expected);
            for (String privateValue : List.of("secret-value", "sample.invalid", "private-prompt", "must-remain-secret"))
                assertFalse(text.contains(privateValue));
            verify(local, times(1)).submit(any(), eq(task.id()));
        } finally {
            logger.detachAppender(sink);
            sink.stop();
        }
    }

    @Test
    void transientPollFailureKeepsRetryAndRedactsExceptionDetails() {
        var exception = new IllegalStateException("private-query", new java.io.IOException("https://private-url"));
        when(video.query("vendor-task")).thenThrow(exception)
                .thenReturn(new VideoResult(VideoResult.Status.SUCCEEDED, "https://stored/video", null, Map.of()));
        var ctx = context("tenant", "transient");
        var task = service.submit(input(Map.of()), ctx).task();
        pollTask(service, task);
        assertEquals("video_poll_failed", store.get("tenant", task.id()).error());
        assertTrue(VideoTaskTrace.cause(exception).contains("IOException"));
        assertFalse(VideoTaskTrace.cause(exception).contains("private"));
        pollTask(service, task);
        assertTrue(service.query(task, ctx).result().success());
        verify(video, times(1)).submit(any());
    }

    @Test
    void restartUsesEncryptedOriginalEndpointAndNeverResubmits() {
        var context = context("tenant", "execution");
        var first = service.submit(input(Map.of("duration", 5)), context);
        assertNotNull(first.task());
        String cipher = store.get("tenant", first.task().id()).endpointCipher();
        assertFalse(cipher.contains("must-remain-secret"));
        assertEquals(
                first.task().id(),
                service.submit(input(Map.of("duration", 5)), context).task().id());
        clearInvocations(models);
        try (var restarted = new VideoTaskService(store, models, codec)) {
            assertNotNull(restarted.query(first.task(), context).task());
            pollTask(restarted, first.task());
            var result = restarted.query(first.task(), context);
            assertTrue(result.result().success());
            verify(models, never()).resolve(anyString(), anyMap());
            verify(models)
                    .create(argThat(saved ->
                            "must-remain-secret".equals(saved.getApiKey()) && "video-v1".equals(saved.getModelName())));
        }
        verify(video, times(1)).submit(any());
    }

    @Test
    void uncertainSubmissionRemainsUnknownAcrossRetry() {
        when(video.submit(any())).thenThrow(new IllegalStateException("connection reset after submit"));
        var context = context("tenant", "uncertain");
        assertFalse(service.submit(input(Map.of()), context).result().success());
        assertFalse(service.submit(input(Map.of()), context).result().success());
        verify(video, times(1)).submit(any());
        assertEquals("UNKNOWN", mapper.selectList(null).getFirst().getStatus());
    }

    @Test
    void invalidParametersAndPromptCannotCreatePaidTasks() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(input(Map.of("duration", 100)), context("tenant", "bad")));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(input(Map.of("invented", true)), context("tenant", "bad")));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(
                        new PluginInvocation(
                                "generate", Map.of("model", Map.of("modelId", "configured"), "prompt", " ")),
                        context("tenant", "bad")));
        verify(video, never()).submit(any());
        assertEquals(0L, mapper.selectCount(null));
    }

    @Test
    void defaultModelUsesTenantConfigurationAndNodeSelectionOverridesIt() {
        var base = context("tenant", "defaults");
        var configured = new PluginContext(
                base.identity(), Map.of("defaultModel", Map.of("modelId", "default-video")), Map.of(), base.host());
        endpoint.setProperties(Map.of("duration", 6, "temperature", 0.5));
        var result = service.submit(
                new PluginInvocation("generate", Map.of("model", Map.of(), "prompt", "A bird")), configured);
        assertNotNull(result.task());
        verify(models).resolve("tenant", Map.of("modelId", "default-video"));
        verify(video).submit(argThat(request -> request.parameters().equals(Map.of("duration", 6))));
        service.submit(
                input(Map.of()),
                new PluginContext(
                        context("tenant", "override").identity(), configured.configuration(), Map.of(), base.host()));
        verify(models).resolve("tenant", Map.of("modelId", "configured"));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(
                        new PluginInvocation("generate", Map.of("prompt", "cat")), context("tenant", "missing")));
    }

    @Test
    void explicitRejectionIsDurablyFailedAndIsNotResubmitted() {
        when(video.submit(any())).thenThrow(new VideoSubmissionRejectedException("video_http_401"));
        var context = context("tenant", "rejected");
        var failed = service.submit(input(Map.of()), context);
        assertFalse(failed.result().success());
        assertFalse(failed.result().error().retryable());
        assertTrue(failed.result().error().message().contains("video_http_401"));
        assertEquals("FAILED", mapper.selectList(null).getFirst().getStatus());
        service.submit(input(Map.of()), context);
        verify(video, times(1)).submit(any());
    }

    @Test
    void vendorTaskOutputRequiresArtifactMaterializationBeforePublicSchema() throws Exception {
        var plugin = new VideoGenerationPlugin(service);
        var configurationFields =
                (Map<?, ?>) plugin.manifest().configurationUiSchema().get("fields");
        assertEquals(List.of("VIDEO"), ((Map<?, ?>) configurationFields.get("defaultModel")).get("modelTypes"));
        assertTrue(plugin.manifest().configurationSchema().contains("defaultModel"));
        var metadata = plugin.manifest().actions().getFirst().metadata();
        assertTrue(metadata.containsKey("workflowNode"));
        assertEquals(true, metadata.get("useDefaultConnection"));
        var ui = (Map<?, ?>) ((Map<?, ?>) metadata.get("uiSchema")).get("fields");
        assertEquals("prompt", ((Map<?, ?>) ui.get("prompt")).get("widget"));
        assertEquals("textarea", ((Map<?, ?>) ui.get("parameters")).get("widget"));
        when(video.query(any()))
                .thenReturn(new VideoResult(
                        VideoResult.Status.SUCCEEDED, "https://media.example/video.mp4", null, Map.of("duration", 5)));
        var context = context("tenant", "output");
        var pending = plugin.execute(input(Map.of()), context);
        pollTask(service, pending.task());
        var completed = plugin.query(input(Map.of()), pending.task(), context);
        var output = (Map<?, ?>) completed.result().data();
        assertEquals(Set.of("taskId", "status", "videoUrl", "usage"), output.keySet());
        assertEquals(pending.task().id(), output.get("taskId"));
        assertEquals("https://media.example/video.mp4", output.get("videoUrl"));
        assertEquals(Map.of("duration", 5), output.get("usage"));
        var schema = com.networknt.schema.SchemaRegistry.withDefaultDialect(
                        com.networknt.schema.SpecificationVersion.DRAFT_2020_12)
                .getSchema(
                        plugin.manifest().actions().getFirst().outputSchema(), com.networknt.schema.InputFormat.JSON);
        // The internal provider result is intentionally not a public file response.
        // The host must attach stored files/video references before satisfying this schema.
        assertFalse(
                schema.validate(io.aigoodle.common.util.JsonUtils.toJson(output), com.networknt.schema.InputFormat.JSON)
                        .isEmpty());
    }

    @Test
    void taskCannotBeQueriedByDifferentTenantOrExecution() {
        var pending = service.submit(input(Map.of()), context("tenant", "one"));
        assertThrows(IllegalArgumentException.class, () -> service.query(pending.task(), context("other", "one")));
        assertThrows(IllegalArgumentException.class, () -> service.query(pending.task(), context("tenant", "two")));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(input(Map.of("duration", 6)), context("tenant", "one")));
        var base = context("tenant", "one");
        var differentUser = new PluginContext(
                new ConnectorExecutionContext("one", "tenant", "another-user", null, null, null, null, Map.of()),
                Map.of(),
                Map.of(),
                base.host());
        assertThrows(IllegalArgumentException.class, () -> service.query(pending.task(), differentUser));
        assertThrows(IllegalArgumentException.class, () -> service.submit(input(Map.of()), differentUser));
        verify(video, never()).query(any());
    }

    @Test
    void wanNativeHttpLifecycleSurvivesRestartAndReturnsVideoOutput() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var submissions = new java.util.concurrent.atomic.AtomicInteger();
        var polls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/v1/", exchange -> {
            String response;
            if (exchange.getRequestMethod().equals("POST")) {
                submissions.incrementAndGet();
                assertEquals("enable", exchange.getRequestHeaders().getFirst("X-DashScope-Async"));
                var body = io.aigoodle.common.util.JsonUtils.parseMap(
                        new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                assertEquals("wan2.6-t2v", body.get("model"));
                assertEquals(Map.of("duration", 5, "size", "1280*720"), body.get("parameters"));
                response = "{\"output\":{\"task_id\":\"wan-task\"}}";
            } else {
                assertEquals("/api/v1/tasks/wan-task", exchange.getRequestURI().getPath());
                response = polls.incrementAndGet() == 1
                        ? "{\"output\":{\"task_status\":\"RUNNING\"}}"
                        : "{\"output\":{\"task_status\":\"SUCCEEDED\",\"video_url\":\"https://media.example/wan.mp4\"},\"usage\":{\"duration\":5}}";
            }
            byte[] bytes = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            endpoint.setProviderName("qwen");
            endpoint.setModelName("wan2.6-t2v");
            endpoint.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/compatible-mode/v1");
            endpoint.setProperties(Map.of("duration", 5, "size", "1280*720"));
            when(models.create(any()))
                    .thenAnswer(call -> new io.aigoodle.model.provider.qwen.WanVideoModel(call.getArgument(0)));
            var plugin = new VideoGenerationPlugin(service);
            var context = context("tenant", "wan-lifecycle");
            var pending = plugin.execute(input(Map.of()), context);
            assertNotNull(pending.task());
            assertNotNull(plugin.query(input(Map.of()), pending.task(), context).task());
            assertEquals(0, polls.get(), "heartbeat must not call Wan");
            pollTask(service, pending.task());
            assertEquals("RUNNING", store.get("tenant", pending.task().id()).status());
            mapper.update(
                    null,
                    new LambdaUpdateWrapper<VideoTaskEntity>()
                            .eq(VideoTaskEntity::getId, pending.task().id())
                            .set(
                                    VideoTaskEntity::getNextPollAt,
                                    java.time.Instant.now().minusSeconds(1)));
            try (var restarted = new VideoTaskService(store, models, codec)) {
                pollTask(restarted, pending.task());
                var result = new VideoGenerationPlugin(restarted).query(input(Map.of()), pending.task(), context);
                assertEquals(
                        Map.of(
                                "taskId",
                                pending.task().id(),
                                "status",
                                "SUCCEEDED",
                                "videoUrl",
                                "https://media.example/wan.mp4",
                                "usage",
                                Map.of("duration", 5)),
                        result.result().data());
            }
            assertEquals(1, submissions.get());
            assertEquals(2, polls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cancellationIsDurableAndPendingUntilVendorStops() {
        when(video.query(any())).thenReturn(new VideoResult(VideoResult.Status.RUNNING, null, null, Map.of()));
        var context = context("tenant", "cancel");
        var pending = service.submit(input(Map.of()), context);
        assertFalse(service.cancel(pending.task(), context).result().success());
        assertTrue(store.get("tenant", pending.task().id()).cancel());
        clearInvocations(video);
        mapper.update(
                null,
                new LambdaUpdateWrapper<VideoTaskEntity>()
                        .eq(VideoTaskEntity::getId, pending.task().id())
                        .set(
                                VideoTaskEntity::getNextPollAt,
                                java.time.Instant.now().minusSeconds(1)));
        when(video.query(any())).thenReturn(new VideoResult(VideoResult.Status.CANCELLED, null, null, Map.of()));
        try (var restarted = new VideoTaskService(store, models, codec)) {
            pollTask(restarted, pending.task());
            restarted.query(pending.task(), context);
        }
        assertEquals("CANCELLED", store.get("tenant", pending.task().id()).status());
        verify(video).cancel("vendor-task");
    }

    @Test
    void committedReservationSurvivesOuterRollbackAndDuplicateDoesNotPoisonCaller() {
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        outer.executeWithoutResult(status -> {
            assertTrue(store.reserve("tx-task", "tx-key", "tenant", "owner", "hash", "cipher"));
            assertFalse(store.reserve("duplicate", "tx-key", "tenant", "owner", "hash", "cipher"));
            assertNotNull(store.byInvocation("tenant", "tx-key"));
            status.setRollbackOnly();
        });
        assertNotNull(store.get("tenant", "tx-task"));
        store.accepted("tenant", "tx-task", "vendor-task");
        var saved = store.get("tenant", "tx-task");
        String lease = store.claim(saved);
        assertNotNull(lease);
        store.finish(saved, lease, "RUNNING", "previous", "error", -1);
        lease = store.claim(saved);
        assertNotNull(lease);
        store.finish(saved, lease, "SUCCEEDED", "done", null, 5);
        var row = mapper.selectById("tx-task");
        assertNull(row.getLeaseToken());
        assertNull(row.getLeaseUntil());
        assertNull(row.getLastError());
        assertEquals(2, row.getAttempts());
    }

    @Test
    void pollLeaseAndBackoffPreventDuplicateQueries() {
        var pending = service.submit(input(Map.of()), context("tenant", "lease"));
        var saved = store.get("tenant", pending.task().id());
        var lease = store.claim(saved);
        assertNotNull(lease);
        assertNull(store.claim(saved));
        store.finish(saved, "wrong-token", "FAILED", null, null, 5);
        assertEquals("QUEUED", store.get("tenant", saved.id()).status());
        store.finish(saved, lease, "RUNNING", null, null, 30);
        assertNull(store.claim(saved));
    }

    @Test
    void managedImageReferencesResolveAfterStableSubmissionHash() {
        var artifacts = mock(io.aigoodle.artifact.ArtifactService.class);
        service.setArtifacts(artifacts);
        String path = "/agent-start/artifacts/" + "a".repeat(64) + "/content";
        when(video.parameterSchema())
                .thenReturn(Map.of("type", "object", "properties", Map.of("image_url", Map.of("type", "string"))));
        when(artifacts.resolveProviderReferences(eq("tenant"), any(), any()))
                .thenReturn(Map.of("image_url", "http://objects.example/image?signed=first"));
        var invocation = input(Map.of("image_url", path));
        var context = context("tenant", "managed-image");
        service.submit(invocation, context);
        service.submit(invocation, context);
        verify(video, times(1)).submit(argThat(request -> "http://objects.example/image?signed=first"
                .equals(request.parameters().get("image_url"))));
        verify(artifacts, times(1)).resolveProviderReferences(eq("tenant"), any(), any());
    }

    private final Map<String, Object> narration =
            Map.of("modelId", "tts-id", "text", "原始口播文案", "voice", "Ethan", "rate", "1.1");
    private final Map<String, Object> portrait = Map.of("artifactId", "321");

    @Test
    void gatewayUsesOwnedInlineImageThenArchivesVideoWithoutFollowingTaskUrl() throws Exception {
        var local = mock(GatewayVideoModel.class);
        when(models.create(any())).thenReturn(local);
        when(local.maxPromptLength()).thenReturn(4000);
        when(local.parameterSchema()).thenReturn(Map.of("type", "object", "properties", Map.of()));
        when(local.submit(any(), anyString())).thenReturn("video_1");
        when(local.query("video_1")).thenReturn(new VideoResult(
                VideoResult.Status.SUCCEEDED, "http://untrusted.invalid/file", null, Map.of()));
        var artifacts = mock(io.aigoodle.artifact.ArtifactService.class);
        service.setArtifacts(artifacts);
        when(artifacts.get("tenant", "user", "321")).thenReturn(new io.aigoodle.artifact.Artifact(
                "321", null, null, null, null, "upload", "首帧", "frame.png", "image", "image/png", 3, "READY", 0, 0, null));
        when(artifacts.open("tenant", "user", "321", 0, 3)).thenReturn(
                new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
        when(artifacts.storeLocalFile(eq("tenant"), eq("user"), anyString(), eq("media.video"), anyString(),
                anyString(), eq("video/mp4"), any(), any())).thenReturn(new io.aigoodle.artifact.ArtifactFile(
                        "999", "video.mp4", "video", "video/mp4", 200, "READY", "https://store/video.mp4", "", ""));
        var ctx = context("tenant", "local-video");
        var task = service.submit(input(Map.of("duration", 10, "img_url", portrait)), ctx).task();
        verify(local).submit(argThat(req -> "data:image/png;base64,AQID".equals(req.parameters().get("img_url"))), eq(task.id()));
        pollTask(service, task);
        var result = store.get("tenant", task.id());
        assertEquals("SUCCEEDED", result.status());
        assertTrue(result.result().contains("https://store/video.mp4"));
        assertFalse(result.result().contains("untrusted"));
        verify(local).download(eq("video_1"), any());
    }

    private VideoNarrator configureNarration() {
        endpoint.setProviderName("qwen");
        endpoint.setModelName("wan2.6-i2v");
        endpoint.setProperties(Map.of("duration", 5));
        var adapter = new io.aigoodle.model.provider.qwen.WanVideoModel(endpoint);
        when(video.parameterSchema()).thenReturn(adapter.parameterSchema());
        when(video.digitalHuman()).thenReturn(adapter.digitalHuman());
        doAnswer(call -> {
            adapter.configureDigitalHuman(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(video).configureDigitalHuman(anyMap(), anyBoolean());
        var artifacts = mock(io.aigoodle.artifact.ArtifactService.class);
        service.setArtifacts(artifacts);
        when(artifacts.get("tenant", "user", "321"))
                .thenReturn(new io.aigoodle.artifact.Artifact(
                        "321",
                        null,
                        null,
                        null,
                        null,
                        "upload",
                        "人物",
                        "frame.png",
                        "image",
                        "image/png",
                        3,
                        "READY",
                        0,
                        0,
                        null));
        when(artifacts.open("tenant", "user", "321", 0, 3))
                .thenAnswer(call -> new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}));
        when(artifacts.get("tenant", "user", "foreign")).thenThrow(new IllegalArgumentException("not found"));
        var speaker = mock(VideoNarrator.class);
        var actual = new io.aigoodle.model.provider.qwen.QwenModelProvider().createVideoNarrator(
                ModelEndpoint.builder().modelType(ModelType.TTS).modelName("qwen3-tts-flash").apiKey("test").build());
        when(speaker.voices()).thenReturn(actual.voices());
        when(speaker.defaultVoice()).thenReturn(actual.defaultVoice());
        when(models.narrator("tenant", "tts-id")).thenReturn(speaker);
        return speaker;
    }

    @Test
    void narrationMatchesTheDigitalHumanVoiceLibrary() throws Exception {
        Path catalog = Path.of("frontend/react-antdx-chat/modules/digital-human/src/speakers.json");
        if (!Files.exists(catalog)) catalog = Path.of("../../..").resolve(catalog);
        var voices = JsonUtils.readTree(Files.readString(catalog)).findValuesAsText("id");
        var speaker = configureNarration();
        assertEquals(voices.size(), speaker.voices().size());
        assertEquals(Set.copyOf(voices), speaker.voices());
        when(speaker.synthesize(anyString(), anyString(), anyDouble()))
                .thenReturn(new VideoNarrator.Audio("https://audio.example/voice.wav", 6));
        for (String voice : List.of("Kiki", "Eldric Sage", "Radio Gol", "Ono Anna", "Seren")) {
            var speech = Map.of("modelId", "tts-id", "text", "口播测试", "voice", voice);
            var request = input(Map.of("img_url", portrait, "narration", speech, "resolution", "720P"));
            assertNotNull(service.submit(request, context("tenant", "take-" + voice)).task());
            verify(speaker).synthesize("口播测试", voice, 1.0);
        }
    }

    @Test
    void tenantChoiceAndAdapterCapabilitiesControlSpeechWithoutProviderNameChecks() {
        configureNarration();
        endpoint.setProviderName("other");
        endpoint.setModelName("custom");
        when(video.digitalHuman()).thenReturn(new DigitalHumanCapabilities(true, false, 4, 12));
        var context = context("tenant", "custom-model");
        assertThrows(IllegalArgumentException.class, () -> service.submit(
                input(Map.of("img_url", portrait, "narration", narration)), context));
        assertThrows(IllegalArgumentException.class, () -> service.submit(
                input(Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "字".repeat(47)))), context));
        verify(models, never()).narrator(anyString(), anyString());
        verify(video, never()).submit(any());
        service.submit(input(Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "你好"),
                "videoModelId", "selected-video")), context);
        verify(models).resolve("tenant", Map.of("modelId", "selected-video"));
        verify(video).submit(argThat(value -> !value.parameters().containsKey("videoModelId")
                && value.parameters().get("duration").equals(4)));
    }

    @Test
    void nativeSpeechBindsThePortraitAndQuotedTextWithoutSynthesizingOrResubmitting() {
        configureNarration();
        String script = "你好，\"朋友\"。\n" + "字".repeat(27);
        var request = input(Map.of("img_url", portrait, "nativeSpeech", Map.of("text", script), "resolution", "720P"));
        var context = context("tenant", "native-speech");
        var first = service.submit(request, context);
        assertEquals(first.task().id(), service.submit(request, context).task().id());
        verify(models, never()).narrator(anyString(), anyString());
        verify(video).submit(argThat(value -> value.prompt().endsWith(JsonUtils.toJson(script))
                && value.parameters().equals(Map.of("duration", 10, "prompt_extend", false,
                        "resolution", "720P", "img_url", "data:image/png;base64,AQID"))));
        assertFalse(request.toString().contains("base64"));
    }

    @Test
    void nativeSpeechValidatesTheTakeBeforeSubmissionAndUsesTheRequestedReplacementDuration() {
        configureNarration();
        var context = context("tenant", "native-replace");
        var speech = Map.of("text", "欢迎来到美丽的雪山！", "targetSeconds", "4.3");
        for (Map<String, Object> params : List.<Map<String, Object>>of(
                Map.of("img_url", portrait, "nativeSpeech", speech, "narration", narration),
                Map.of("img_url", portrait, "nativeSpeech", speech, "audio_url", "https://audio.example.com"),
                Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "文案", "rate", 1)),
                Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "字".repeat(59))),
                Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "字".repeat(22), "targetSeconds", 3)),
                Map.of("img_url", portrait, "nativeSpeech", Map.of("text", "文案", "targetSeconds", "NaN")),
                Map.of("img_url", "https://example.com/image", "nativeSpeech", speech),
                Map.of("img_url", Map.of("artifactId", "foreign"), "nativeSpeech", speech))) {
            assertThrows(IllegalArgumentException.class, () -> service.submit(input(params), context));
        }
        verify(video, never()).submit(any());
        service.submit(input(Map.of("img_url", portrait, "nativeSpeech", speech)), context);
        verify(video).submit(argThat(value -> value.parameters().get("duration").equals(4)));
        verify(models, never()).narrator(anyString(), anyString());
    }

    @Test
    void usesActualAudioDurationAndSubmitsOnlyOnceAcrossReplay() {
        var speaker = configureNarration();
        when(speaker.synthesize("原始口播文案", "Ethan", 1.1))
                .thenReturn(new VideoNarrator.Audio("https://audio.example/voice.wav?signature=private", 8.02));
        var request = input(Map.of("img_url", portrait, "narration", narration, "resolution", "720P"));
        var context = context("tenant", "digital-human");
        var first = service.submit(request, context);
        assertNotNull(first.task());
        assertEquals(first.task().id(), service.submit(request, context).task().id());
        verify(speaker, times(1)).synthesize(anyString(), anyString(), anyDouble());
        verify(video, times(1)).submit(argThat(value -> value.parameters()
                .equals(Map.of(
                        "duration",
                        9,
                        "prompt_extend",
                        false,
                        "resolution",
                        "720P",
                        "img_url",
                        "data:image/png;base64,AQID",
                        "audio_url",
                        "https://audio.example/voice.wav?signature=private"))));
        assertFalse(first.toString().contains("private"));
        assertFalse(request.toString().contains("base64"));
        assertFalse(request.toString().contains("private"));
    }

    @Test
    void refusesShortLongOrFailedSpeechWithoutResubmissionOrLeakingCredentials() {
        var speaker = configureNarration();
        when(speaker.synthesize(anyString(), anyString(), anyDouble()))
                .thenReturn(new VideoNarrator.Audio("https://audio.example/short.wav", 2.99))
                .thenReturn(new VideoNarrator.Audio("https://audio.example/long.wav", 15.001))
                .thenThrow(new VideoNarrator.Failure(VideoNarrator.Problem.MODEL))
                .thenThrow(new VideoNarrator.Failure(VideoNarrator.Problem.FORMAT))
                .thenThrow(new IllegalStateException("private-token"));
        for (String code : List.of("narration_too_short", "narration_too_long", "narration_model", "narration_format", "narration_failed")) {
            var request = input(Map.of("img_url", portrait, "narration", narration));
            for (int i = 0; i < 2; i++) {
                var error = service.submit(request, context("tenant", code))
                        .result()
                        .error();
                assertEquals(code, error.code());
                assertFalse(error.retryable());
                assertFalse(error.message().contains("private-token"));
            }
        }
        verify(speaker, times(5)).synthesize(anyString(), anyString(), anyDouble());
        verify(video, never()).submit(any());
    }

    @Test
    void blocksForeignPortraitUntrustedAudioAndInvalidNarrationBeforeCharging() {
        var speaker = configureNarration();
        var context = context("tenant", "invalid-speech");
        for (Map<String, Object> bad : List.<Map<String, Object>>of(
                Map.of("img_url", portrait, "audio_url", "https://audio.example/untrusted.wav"),
                Map.of("img_url", "https://photo.example/frame.png", "narration", narration),
                Map.of("img_url", Map.of("artifactId", "foreign"), "narration", narration),
                Map.of("img_url", portrait, "narration", Map.of("modelId", "tts-id", "text", "a".repeat(201))),
                Map.of("img_url", portrait, "narration", Map.of("modelId", "tts-id", "text", "hello", "rate", "NaN")),
                Map.of(
                        "img_url",
                        portrait,
                        "narration",
                        Map.of("modelId", "tts-id", "text", "hello", "voice", "unknown")),
                Map.of("img_url", portrait, "narration", Map.of("modelId", "tts-id", "text", "hello", "apiKey", "bad")),
                Map.of("img_url", portrait, "narration", narration, "resolution", "invalid"))) {
            assertThrows(IllegalArgumentException.class, () -> service.submit(input(bad), context));
        }
        endpoint.setModelName("wan2.6-t2v");
        when(video.digitalHuman()).thenReturn(DigitalHumanCapabilities.NONE);
        assertThrows(
                IllegalArgumentException.class,
                () -> service.submit(input(Map.of("img_url", portrait, "narration", narration)), context));
        verify(speaker, never()).synthesize(anyString(), anyString(), anyDouble());
        verify(video, never()).submit(any());
        assertEquals(0L, mapper.selectCount(null));
    }
}
