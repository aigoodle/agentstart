package io.aigoodle.model.service;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.model.ModelTestApplication;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.entity.ProviderCredentialEntity;
import io.aigoodle.model.enums.DefaultModelType;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Full persistence round-trip on H2: register a model, read it back, resolve its
 * (decrypted, merged) endpoint and obtain a cached runtime instance.
 */
@SpringBootTest(classes = ModelTestApplication.class)
class ModelServiceIntegrationTest {

    @Autowired
    private ModelService modelService;

    @Autowired
    private ProviderCredentialService credentialService;

    @Autowired
    private ProviderModelSettingsService modelSettingsService;

    @Test
    void defaultPreviewDoesNotMaterializeProviderModels() {
        String tenant = "preview-only-default";
        modelSettingsService.setDefault(tenant, "openai", "offline", ModelType.LLM);
        ModelEntity preview = modelService.previewDefault(tenant, ModelType.LLM);
        assertEquals("offline", preview.getModelName());
        assertNull(preview.getId());
        assertTrue(modelService.listByType(tenant, ModelType.LLM).isEmpty());
        assertNotNull(modelService.getDefault(tenant, ModelType.LLM).getId());
    }

    @Test
    void previewUsesTenantCredentialsWithoutCreatingOrOverwritingModels() {
        String tenant = "model-preview";
        credentialService.upsertPrimary(tenant, "openai", Map.of("apiKey", "test-key"));
        var preview = modelService.findOrPreview(tenant, "openai", "video", ModelType.VIDEO);
        assertNull(preview.getId());
        assertEquals("test-key", modelService.resolveEndpoint(preview).getApiKey());
        assertTrue(modelService.listByType(tenant, ModelType.VIDEO).isEmpty());
        assertNull(modelService
                .findOrPreview("outside", "openai", "video", ModelType.VIDEO)
                .getCredentialId());
        var saved = modelService.findOrMaterialize(tenant, "openai", "video", ModelType.VIDEO);
        assertNotNull(saved.getId());
        assertEquals(
                saved.getId(),
                modelService
                        .findOrPreview(tenant, "openai", "video", ModelType.VIDEO)
                        .getId());
    }

    @Test
    void visionDefaultRoundTripsIndependentlyAndResolvesAsLlm() {
        String tenant = "vision-defaults";
        modelSettingsService.setDefault(tenant, "openai", "text-reasoning", ModelType.LLM);
        modelSettingsService.setDefault(tenant, "openai", "gpt-4o", DefaultModelType.VISION);
        assertEquals(
                "text-reasoning",
                modelSettingsService.getDefault(tenant, ModelType.LLM).getModelName());
        assertEquals(
                "gpt-4o",
                modelSettingsService
                        .listDefaults(tenant)
                        .get(DefaultModelType.VISION)
                        .getModelName());
        ModelEntity vision = modelService.getVisionDefault(tenant);
        assertEquals("gpt-4o", vision.getModelName());
        assertEquals(ModelType.LLM, vision.getModelType());
        modelSettingsService.setDefault(tenant, "openai", "gpt-4o-mini", DefaultModelType.VISION);
        assertEquals("gpt-4o-mini", modelService.getVisionDefault(tenant).getModelName());
        assertEquals(
                "text-reasoning", modelService.getDefault(tenant, ModelType.LLM).getModelName());
        modelSettingsService.clearProviderDefaults(tenant, "openai");
        assertNull(modelService.getVisionDefault(tenant));
    }

    @Test
    void understandingImageAndVideoDefaultsPersistIndependentlyAndReplaceLegacySelections() {
        String tenant = "separate-visual";
        modelSettingsService.setDefault(tenant, "openai", "reasoning", ModelType.LLM);
        modelSettingsService.setDefault(tenant, "qwen", "wan2.6-t2v", DefaultModelType.VISION_VIDEO);
        assertEquals(
                "wan2.6-t2v", modelService.getDefault(tenant, ModelType.VIDEO).getModelName());
        assertNull(modelService.getVisionDefault(tenant));
        modelSettingsService.setDefault(tenant, "openai", "vision-chat", DefaultModelType.VISION);
        modelSettingsService.setDefault(tenant, "openai", "image-model", ModelType.IMAGE);
        modelSettingsService.setDefault(tenant, "qwen", "new-video", ModelType.VIDEO);
        assertNull(modelSettingsService.getDefault(tenant, DefaultModelType.VISION_VIDEO));
        assertEquals("vision-chat", modelService.getVisionDefault(tenant).getModelName());
        assertEquals(ModelType.LLM, modelService.getVisionDefault(tenant).getModelType());
        assertEquals(
                "image-model", modelService.getDefault(tenant, ModelType.IMAGE).getModelName());
        assertEquals(
                ModelType.IMAGE,
                modelService.getDefault(tenant, ModelType.IMAGE).getModelType());
        assertEquals(
                "new-video", modelService.getDefault(tenant, ModelType.VIDEO).getModelName());
        assertEquals(
                ModelType.VIDEO,
                modelService.getDefault(tenant, ModelType.VIDEO).getModelType());
        assertEquals("reasoning", modelService.getDefault(tenant, ModelType.LLM).getModelName());
    }

    @Autowired
    private ProviderDefinitionService definitionService;

    @Test
    void tenantAliasReusesInstalledTransportWithoutSharingCredentials() {
        String alias = "partner-chat";
        var definition = new io.aigoodle.model.entity.ProviderDefinitionEntity();
        definition.setTenantId("partner-a");
        definition.setName(alias);
        definition.setLabel("Partner");
        definition.setImplementationKey("openai-compatible");
        definition.setSupportedModelTypes("[\"LLM\"]");
        definition.setCredentialSchema("[]");
        definitionService.upsert(definition);
        var registration = ModelRegistration.builder()
                .providerName(alias)
                .tenantId("partner-a")
                .modelName("chat-a")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "offline-test", "baseUrl", "https://partner.example/v1"))
                .build();
        var instance = modelService.getModelInstance(
                "partner-a", modelService.register(registration).getId());
        assertEquals(alias, instance.getEndpoint().getProviderName());
        assertNotNull(instance.getChatClient());
        registration.setModelType(ModelType.TEXT_EMBEDDING);
        assertThrows(io.aigoodle.common.exception.PlatformException.class, () -> modelService.register(registration));
        registration.setTenantId("partner-b");
        registration.setModelType(ModelType.LLM);
        assertThrows(io.aigoodle.common.exception.PlatformException.class, () -> modelService.register(registration));
    }

    @Test
    void repairsOldImageClassificationAndPreservesTenantSettingsAndRuntimeIds() {
        String tenant = "image-repair";
        String name = "qwen-image-2.0-pro";
        var old = new io.aigoodle.model.entity.PredefinedModelEntity();
        old.setTenantId(tenant);
        old.setProviderName("openai");
        old.setModel(name);
        old.setLabel(name);
        old.setModelType(ModelType.LLM);
        old.setFeatures("[\"TOOL_CALL\"]");
        definitionService.upsertPredefined(old);
        var runtime = modelService.register(ModelRegistration.builder()
                .tenantId(tenant)
                .providerName("openai")
                .modelName(name)
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "test-key"))
                .build());
        modelSettingsService.setEnabled(tenant, "openai", name, ModelType.LLM, true);
        modelSettingsService.setDefault(tenant, "openai", name, ModelType.LLM);
        modelSettingsService.setEnabled("other-image-tenant", "openai", name, ModelType.LLM, true);
        modelService.repairImageModelType(tenant, "openai", name);
        assertNull(definitionService.findPredefined(tenant, "openai", name, ModelType.LLM));
        assertEquals(
                "[]",
                definitionService
                        .findPredefined(tenant, "openai", name, ModelType.IMAGE)
                        .getFeatures());
        assertTrue(modelSettingsService.isEnabled(tenant, "openai", name, ModelType.IMAGE));
        assertNull(modelSettingsService.findSetting(tenant, "openai", name, ModelType.LLM));
        assertTrue(modelSettingsService.isEnabled("other-image-tenant", "openai", name, ModelType.LLM));
        assertEquals(
                name, modelSettingsService.getDefault(tenant, ModelType.IMAGE).getModelName());
        assertNull(modelSettingsService.getDefault(tenant, ModelType.LLM));
        assertEquals(
                ModelType.IMAGE, modelService.require(tenant, runtime.getId()).getModelType());
        assertEquals(
                runtime.getEncryptedConfig(),
                modelService.require(tenant, runtime.getId()).getEncryptedConfig());
        modelService.repairImageModelType(tenant, "openai", name);
        assertTrue(modelSettingsService.isEnabled(tenant, "openai", name, ModelType.IMAGE));
    }

    @Test
    void imageRepairKeepsExistingImageOffStateAndDefaultAndAvoidsDuplicateCatalogRows() {
        String tenant = "image-existing";
        String name = "qwen-image-2.0";
        for (ModelType type : List.of(ModelType.LLM, ModelType.IMAGE)) {
            var row = new io.aigoodle.model.entity.PredefinedModelEntity();
            row.setTenantId(tenant);
            row.setProviderName("openai");
            row.setModel(name);
            row.setLabel(name);
            row.setModelType(type);
            definitionService.upsertPredefined(row);
        }
        modelSettingsService.setEnabled(tenant, "openai", name, ModelType.LLM, true);
        modelSettingsService.setDefault(tenant, "openai", "another-image", ModelType.IMAGE);
        modelSettingsService.setDefault(tenant, "openai", name, ModelType.LLM);
        modelService.repairImageModelType(tenant, "openai", name);
        assertFalse(modelSettingsService.isEnabled(tenant, "openai", name, ModelType.IMAGE));
        assertEquals(
                "another-image",
                modelSettingsService.getDefault(tenant, ModelType.IMAGE).getModelName());
        assertNull(modelSettingsService.getDefault(tenant, ModelType.LLM));
        assertEquals(1, definitionService.listPredefined(tenant, "openai").size());
    }

    @Test
    void registerResolveAndInstantiate() {
        ModelEntity entity = modelService.register(ModelRegistration.builder()
                .tenantId("acme")
                .providerName("openai")
                .modelName("gpt-4o-mini")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "sk-integration", "baseUrl", "https://api.example.com"))
                .asDefault(true)
                .build());

        assertNotNull(entity.getId());

        // persisted + readable
        ModelEntity loaded = modelService.require("acme", entity.getId());
        assertEquals("openai", loaded.getProviderName());
        assertEquals(ModelType.LLM, loaded.getModelType());
        assertNotEquals("sk-integration", loaded.getEncryptedConfig(), "secret must be encrypted at rest");

        // endpoint decrypts + splits apiKey/baseUrl
        ModelEndpoint endpoint = modelService.resolveEndpoint("acme", entity.getId());
        assertEquals("sk-integration", endpoint.getApiKey());
        assertEquals("https://api.example.com", endpoint.getBaseUrl());

        // runtime instance
        assertNotNull(modelService.getModelInstance("acme", entity.getId()).getChatClient());

        // default lookup
        ModelEntity def = modelService.getDefault("acme", ModelType.LLM);
        assertEquals(entity.getId(), def.getId());

        // listing by type
        List<ModelEntity> llms = modelService.listByType("acme", ModelType.LLM);
        assertEquals(1, llms.size());
    }

    @Test
    void updateCredentialsMergesPatchIntoExisting() {
        ModelEntity entity = modelService.register(ModelRegistration.builder()
                .tenantId("rotate")
                .providerName("openai")
                .modelName("gpt-4o")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "sk-old", "baseUrl", "https://old.example.com"))
                .build());

        // Rotate ONLY the apiKey — baseUrl should survive.
        modelService.updateCredentials("rotate", entity.getId(), Map.of("apiKey", "sk-new"));

        ModelEndpoint endpoint = modelService.resolveEndpoint("rotate", entity.getId());
        assertEquals("sk-new", endpoint.getApiKey(), "apiKey should be replaced");
        assertEquals(
                "https://old.example.com", endpoint.getBaseUrl(), "baseUrl should be preserved by the merge semantics");

        // Empty patch is a no-op.
        modelService.updateCredentials("rotate", entity.getId(), Map.of());
        endpoint = modelService.resolveEndpoint("rotate", entity.getId());
        assertEquals("sk-new", endpoint.getApiKey());
        assertEquals("https://old.example.com", endpoint.getBaseUrl());
    }

    @Test
    void onlyOneDefaultPerType() {
        modelService.register(ModelRegistration.builder()
                .tenantId("dft")
                .providerName("openai")
                .modelName("gpt-4o")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "k1"))
                .asDefault(true)
                .build());
        ModelEntity second = modelService.register(ModelRegistration.builder()
                .tenantId("dft")
                .providerName("deepseek")
                .modelName("deepseek-chat")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "k2"))
                .asDefault(true)
                .build());

        ModelEntity def = modelService.getDefault("dft", ModelType.LLM);
        assertEquals(second.getId(), def.getId(), "registering a new default unsets the previous one");
    }

    @Test
    void sharedProviderCredentialIsInherited() {
        ProviderCredentialEntity credential = credentialService.save(new ProviderCredentialRegistration(
                "shared",
                "openai",
                "team-key",
                Map.of("apiKey", "sk-shared", "baseUrl", "https://shared.example.com")));

        ModelEntity model = modelService.register(ModelRegistration.builder()
                .tenantId("shared")
                .providerName("openai")
                .modelName("gpt-4o")
                .modelType(ModelType.LLM)
                .credentialId(credential.getId())
                .build());

        ModelEndpoint endpoint = modelService.resolveEndpoint("shared", model.getId());
        assertEquals("sk-shared", endpoint.getApiKey());
        assertEquals("https://shared.example.com", endpoint.getBaseUrl());
    }

    @Test
    void validateRejectsMissingApiKey() {
        assertThrows(
                RuntimeException.class,
                () -> modelService.validate(ModelRegistration.builder()
                        .providerName("openai")
                        .modelName("gpt-4o")
                        .modelType(ModelType.LLM)
                        .credentials(Map.of())
                        .build()));
    }

    @Test
    void tenantScopedManagementCannotReadOrMutateAnotherTenantsModel() {
        ModelEntity owned = modelService.register(ModelRegistration.builder()
                .tenantId("isolated-a")
                .providerName("openai")
                .modelName("gpt-4o-mini")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "tenant-a-secret"))
                .build());

        assertThrows(RuntimeException.class, () -> modelService.require("isolated-b", owned.getId()));
        assertThrows(
                RuntimeException.class,
                () -> modelService.updateCredentials("isolated-b", owned.getId(), Map.of("apiKey", "attacker-secret")));
        assertThrows(RuntimeException.class, () -> modelService.setEnabled("isolated-b", owned.getId(), false));
        assertThrows(RuntimeException.class, () -> modelService.delete("isolated-b", owned.getId()));

        ModelEntity stillOwned = modelService.require("isolated-a", owned.getId());
        assertTrue(stillOwned.getEnabled());
        assertEquals("tenant-a-secret", modelService.resolveEndpoint(stillOwned).getApiKey());
    }

    @Test
    void persistenceGuardRejectsTenantArgumentsThatDisagreeWithHostContext() {
        ModelEntity owned = modelService.register(ModelRegistration.builder()
                .tenantId("guard-a")
                .providerName("openai")
                .modelName("gpt-4o-mini")
                .modelType(ModelType.LLM)
                .credentials(Map.of("apiKey", "guard-secret"))
                .build());
        CurrentUser tenantA =
                CurrentUser.builder().tenantId("guard-a").userId("employee-a").build();

        ModelEntity visible = UserContextHolder.callAs(tenantA, () -> modelService.require("guard-a", owned.getId()));
        assertEquals(owned.getId(), visible.getId());
        assertThrows(
                RuntimeException.class,
                () -> UserContextHolder.callAs(tenantA, () -> modelService.require("guard-b", owned.getId())));
        assertThrows(
                RuntimeException.class,
                () -> UserContextHolder.callAs(
                        tenantA,
                        () -> modelService.register(ModelRegistration.builder()
                                .tenantId("guard-b")
                                .providerName("openai")
                                .modelName("gpt-4o")
                                .modelType(ModelType.LLM)
                                .credentials(Map.of("apiKey", "foreign"))
                                .build())));
    }

    @Test
    void persistenceGuardProtectsCredentialsSettingsAndTenantDefaults() {
        ProviderCredentialEntity credential = credentialService.save(new ProviderCredentialRegistration(
                "security-a", "openai", "primary", Map.of("apiKey", "security-secret")));
        CurrentUser tenantA =
                CurrentUser.builder().tenantId("security-a").userId("admin-a").build();

        Map<String, Object> decoded = UserContextHolder.callAs(
                tenantA, () -> credentialService.decodeCredentials("security-a", credential.getId()));
        assertEquals("security-secret", decoded.get("apiKey"));
        assertThrows(
                RuntimeException.class,
                () -> UserContextHolder.callAs(
                        tenantA, () -> credentialService.decodeCredentials("security-b", credential.getId())));

        UserContextHolder.runAs(tenantA, () -> {
            modelSettingsService.setEnabled("security-a", "openai", "gpt-4o-mini", ModelType.LLM, true);
            modelSettingsService.setDefault("security-a", "openai", "gpt-4o-mini", ModelType.LLM);
        });
        assertThrows(
                RuntimeException.class,
                () -> UserContextHolder.callAs(
                        tenantA,
                        () -> modelSettingsService.findSetting("security-b", "openai", "gpt-4o-mini", ModelType.LLM)));
        assertThrows(
                RuntimeException.class,
                () -> UserContextHolder.callAs(
                        tenantA, () -> modelSettingsService.getDefault("security-b", ModelType.LLM)));
    }
}
