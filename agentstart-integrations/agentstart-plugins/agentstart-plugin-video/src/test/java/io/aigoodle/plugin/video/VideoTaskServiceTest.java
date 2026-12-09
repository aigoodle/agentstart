package io.aigoodle.plugin.video;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.aigoodle.common.crypto.AesGcmTextEncryptor;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.CredentialCodec;
import io.aigoodle.model.video.*;
import io.aigoodle.plugin.*;
import io.aigoodle.plugin.video.entity.VideoTaskEntity;
import io.aigoodle.plugin.video.mapper.VideoTaskMapper;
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
        assertEquals("hidden", ((Map<?, ?>) ui.get("parameters")).get("widget"));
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
}
