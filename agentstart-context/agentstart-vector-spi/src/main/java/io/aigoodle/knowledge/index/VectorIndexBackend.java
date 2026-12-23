package io.aigoodle.knowledge.index;

import io.aigoodle.ai.embedding.EmbeddingModel;
import java.util.ServiceLoader;

/**
 * 默认内存索引的构建入口。外部向量库仍优先使用业务模块的 VectorStoreFactory。
 * JDBC 独立定义，单纯使用向量契约或内存实现时无需引入 Spring JDBC。
 */
@FunctionalInterface
public interface VectorIndexBackend {
    VectorIndex inMemory(EmbeddingModel embedding);

    /** 普通 Java 宿主按需发现后端，禁止在实现不唯一时按类路径顺序选取。 */
    static <T extends VectorIndexBackend> T discover(Class<T> type) {
        var providers = ServiceLoader.load(type).stream().iterator();
        if (!providers.hasNext()) throw new IllegalStateException("缺少向量索引适配模块 " + type.getSimpleName());
        var provider = providers.next();
        if (providers.hasNext()) throw new IllegalStateException("发现多个向量索引后端，请显式指定 " + type.getSimpleName());
        return provider.get();
    }
}
