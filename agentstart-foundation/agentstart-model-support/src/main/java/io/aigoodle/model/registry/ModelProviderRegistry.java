package io.aigoodle.model.registry;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Holds every {@link ModelProvider} discovered in the application context, keyed by
 * provider name. Third-party providers published as Spring beans are included
 * automatically.
 * <p>
 * Precedence: the <b>first</b> entry to claim a name wins. The auto-configuration
 * feeds application-published beans before built-in presets, so a starter jar
 * shipping its own {@code "zhipu"} provider transparently overrides the built-in
 * OpenAI-compatible {@code "zhipu"} preset.
 */
public class ModelProviderRegistry {

    private final Map<String, ModelProvider> providers = new LinkedHashMap<>();
    /** Secondary lookup by implementation key (Dify-parity: DB row → Java impl). */
    private final Map<String, ModelProvider> byImplKey = new LinkedHashMap<>();

    /** 持久化定义通过回调接入，通用注册表不依赖数据库，也不缓存租户结果。 */
    public record Alias(String implementationKey, Set<ModelType> types) {}

    @FunctionalInterface
    public interface AliasResolver {
        Alias find(String tenantId, String name);
    }

    private final AliasResolver aliases;

    private record ModelKey(String provider, String model) {}

    private final Map<ModelKey, Set<ModelFeature>> overrides = new LinkedHashMap<>();

    public ModelProviderRegistry(List<ModelProvider> providerBeans) {
        this(providerBeans, List.of());
    }

    public ModelProviderRegistry(List<ModelProvider> providerBeans, List<ModelCapabilityRule> rules) {
        this(providerBeans, rules, (tenantId, name) -> null);
    }

    public ModelProviderRegistry(
            List<ModelProvider> providerBeans, List<ModelCapabilityRule> rules, AliasResolver aliases) {
        this.aliases = aliases;
        if (providerBeans != null) {
            for (ModelProvider provider : providerBeans) {
                // 被覆盖的实现不能通过另一个实现键进入运行时。
                if (providers.putIfAbsent(provider.getName().toLowerCase(Locale.ROOT), provider) != null) continue;
                byImplKey.putIfAbsent(provider.implementationKey().toLowerCase(Locale.ROOT), provider);
            }
        }
        for (var rule : rules) {
            var key = new ModelKey(rule.provider(), rule.model());
            if (!get(rule.provider()).supports(ModelType.LLM) || overrides.putIfAbsent(key, rule.features()) != null)
                throw new IllegalArgumentException("无效或重复的模型能力规则：" + key);
        }
    }

    /** 目录、默认模型选择和运行时共享。规则优先于旧目录，显式空集合也有效。 */
    public Set<ModelFeature> features(String provider, String model, ModelType type, Set<ModelFeature> stored) {
        if (type == ModelType.LLM && provider != null) {
            String name = provider.toLowerCase(Locale.ROOT);
            var override = overrides.get(new ModelKey(name, model));
            if (override != null) return override;
            var registered = providers.get(name);
            if (registered != null && model != null) {
                var declared = registered.featureOverride(model);
                if (declared.isPresent()) return Set.copyOf(declared.get());
            }
        }
        return BuiltinModelProviders.enrichKnownFeatures(model, type, stored);
    }

    /** 只复用已安装的实现；原始别名仍用于端点、凭证和计量。 */
    public ModelProvider resolve(String tenantId, String name, ModelType type) {
        if (contains(name) || name == null) return get(name);
        var alias = aliases.find(tenantId, name);
        ModelProvider provider = alias == null ? null : getByImplementationKey(alias.implementationKey());
        if (provider == null) throw new PlatformException("provider_not_found", "未找到已启用的供应商实现：" + name, null);
        if (type != null && (!alias.types().contains(type) || !provider.supports(type)))
            throw new PlatformException("model_type_unsupported", "供应商不支持该类型：" + name, null);
        return provider;
    }

    public ModelProvider get(String providerName) {
        if (providerName == null) {
            throw new PlatformException("provider_name_required", "Provider name must not be null", null);
        }
        ModelProvider provider = providers.get(providerName.toLowerCase(Locale.ROOT));
        if (provider == null) {
            // Fall back to impl key — supports DB definitions whose `name` differs
            // from their Java implementation ("my-openai-proxy" → openai bean).
            provider = byImplKey.get(providerName.toLowerCase(Locale.ROOT));
        }
        if (provider == null) {
            throw new PlatformException(
                    "provider_not_found",
                    "No model provider registered with name or impl-key '" + providerName + "'. Registered: "
                            + providers.keySet(),
                    null);
        }
        return provider;
    }

    /** Look up a Java implementation bean by its stable impl key. */
    public ModelProvider getByImplementationKey(String implKey) {
        if (implKey == null) return null;
        return byImplKey.get(implKey.toLowerCase(Locale.ROOT));
    }

    public boolean contains(String providerName) {
        return providerName != null
                && (providers.containsKey(providerName.toLowerCase(Locale.ROOT))
                        || byImplKey.containsKey(providerName.toLowerCase(Locale.ROOT)));
    }

    public Collection<ModelProvider> all() {
        return List.copyOf(providers.values());
    }

    public List<String> names() {
        return List.copyOf(providers.keySet());
    }

    public List<String> implementationKeys() {
        return List.copyOf(byImplKey.keySet());
    }
}
