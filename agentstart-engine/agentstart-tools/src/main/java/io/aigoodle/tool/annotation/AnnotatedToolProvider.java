package io.aigoodle.tool.annotation;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.*;
import java.lang.reflect.*;
import java.util.*;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.*;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;

/** Binds platform tool annotations to the platform registry without an orchestration SDK. */
public final class AnnotatedToolProvider implements ToolProvider, BeanPostProcessor, SmartInitializingSingleton {
    private final Map<String, ToolDefinition> discovered = new LinkedHashMap<>();
    private final ObjectProvider<ToolRegistry> registries;

    public AnnotatedToolProvider(ObjectProvider<ToolRegistry> registries) {
        this.registries = registries;
    }

    public Object postProcessAfterInitialization(Object bean, String beanName) {
        Map<Method, Tool> methods = MethodIntrospector.selectMethods(
                AopUtils.getTargetClass(bean), (MethodIntrospector.MetadataLookup<Tool>)
                        method -> AnnotatedElementUtils.findMergedAnnotation(method, Tool.class));
        methods.forEach((method, annotation) -> {
            Method callable = AopUtils.selectInvocableMethod(method, bean.getClass());
            callable.trySetAccessible();
            var parameters = method.getParameters();
            var properties = new LinkedHashMap<String, Object>();
            var required = new ArrayList<String>();
            var names = new ArrayList<String>();
            for (Parameter parameter : parameters) {
                ToolParam setting = parameter.getAnnotation(ToolParam.class);
                String name = setting == null || setting.name().isBlank() ? parameter.getName() : setting.name();
                if (properties.containsKey(name))
                    throw new IllegalArgumentException("Duplicate tool parameter: " + name);
                names.add(name);
                var schema =
                        schema(JsonUtils.mapper().constructType(parameter.getParameterizedType()), new HashSet<>());
                if (setting != null && !setting.description().isBlank())
                    schema.put("description", setting.description());
                properties.put(name, schema);
                if (setting == null || setting.required()) required.add(name);
            }
            String schema = JsonUtils.toJson(Map.of("type", "object", "properties", properties, "required", required));
            String name = annotation.name().isBlank() ? method.getName() : annotation.name();
            var definition = new ToolDefinition() {
                public String name() {
                    return name;
                }

                public String description() {
                    return annotation.description();
                }

                public String inputSchema() {
                    return schema;
                }

                public Object execute(Map<String, Object> arguments) {
                    Object[] input = new Object[parameters.length];
                    for (int i = 0; i < input.length; i++) {
                        String key = names.get(i);
                        if (required.contains(key) && !arguments.containsKey(key))
                            throw new IllegalArgumentException("Missing tool argument: " + key);
                        input[i] = JsonUtils.mapper()
                                .convertValue(
                                        arguments.get(key),
                                        JsonUtils.mapper().constructType(parameters[i].getParameterizedType()));
                    }
                    try {
                        Object result = callable.invoke(bean, input);
                        if (result instanceof reactor.core.publisher.Mono<?> mono) return mono.block();
                        if (result instanceof reactor.core.publisher.Flux<?> flux)
                            return flux.collectList().block();
                        if (result instanceof java.util.concurrent.CompletionStage<?> future)
                            return future.toCompletableFuture().join();
                        return result;
                    } catch (InvocationTargetException failure) {
                        if (failure.getCause() instanceof RuntimeException cause) throw cause;
                        throw new IllegalStateException("Tool invocation failed", failure.getCause());
                    } catch (ReflectiveOperationException failure) {
                        throw new IllegalStateException("Tool method is not invocable", failure);
                    }
                }
            };
            if (discovered.putIfAbsent(name, definition) != null)
                throw new IllegalArgumentException("Duplicate annotated tool: " + name);
        });
        return bean;
    }

    private static Map<String, Object> schema(com.fasterxml.jackson.databind.JavaType type, Set<Class<?>> path) {
        var result = new LinkedHashMap<String, Object>();
        Class<?> raw = type.getRawClass();
        if (raw.isEnum()) {
            result.put("type", "string");
            result.put(
                    "enum",
                    Arrays.stream(raw.getEnumConstants()).map(Object::toString).toList());
        } else if (raw == boolean.class || raw == Boolean.class) result.put("type", "boolean");
        else if (raw == byte.class
                || raw == short.class
                || raw == int.class
                || raw == long.class
                || Number.class.isAssignableFrom(raw))
            result.put(
                    "type",
                    raw == float.class
                                    || raw == double.class
                                    || raw == Float.class
                                    || raw == Double.class
                                    || raw == java.math.BigDecimal.class
                            ? "number"
                            : "integer");
        else if (raw == float.class || raw == double.class) result.put("type", "number");
        else if (type.isArrayType() || type.isCollectionLikeType()) {
            result.put("type", "array");
            result.put(
                    "items",
                    schema(
                            type.getContentType() == null
                                    ? JsonUtils.mapper().constructType(Object.class)
                                    : type.getContentType(),
                            new HashSet<>(path)));
        } else if (type.isMapLikeType() || raw == Object.class) {
            result.put("type", "object");
            result.put("additionalProperties", true);
        } else if (CharSequence.class.isAssignableFrom(raw)
                || raw == char.class
                || raw == Character.class
                || raw.getPackageName().startsWith("java.time")
                || raw == UUID.class) result.put("type", "string");
        else {
            result.put("type", "object");
            if (!path.add(raw)) {
                result.put("additionalProperties", true);
                return result;
            }
            var properties = new LinkedHashMap<String, Object>();
            for (var property :
                    JsonUtils.mapper().getSerializationConfig().introspect(type).findProperties()) {
                if (property.getPrimaryMember() != null)
                    properties.put(
                            property.getName(),
                            schema(property.getPrimaryMember().getType(), new HashSet<>(path)));
            }
            result.put("properties", properties);
        }
        return result;
    }

    public List<ToolDefinition> getTools() {
        return List.copyOf(discovered.values());
    }

    public void afterSingletonsInstantiated() {
        var registry = registries.getIfAvailable();
        if (registry != null) registry.refresh();
    }
}
