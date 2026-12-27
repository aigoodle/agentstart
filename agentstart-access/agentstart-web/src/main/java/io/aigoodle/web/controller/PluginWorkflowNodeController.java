package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.plugin.runtime.PluginWorkflowCatalog;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 读取注册目录不会安装插件、调用外部服务或提交任务。 */
@RestController
@ConditionalOnBean(PluginWorkflowCatalog.class)
public class PluginWorkflowNodeController {
    private final PluginWorkflowCatalog catalog;

    public PluginWorkflowNodeController(PluginWorkflowCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/workflow-plugin-nodes")
    public Mono<ApiResponse<List<PluginWorkflowCatalog.Entry>>> list() {
        var caller = UserContextHolder.get();
        return Mono.deferContextual(context -> {
            var principal = UserContextHolder.getReactive(context).orElse(caller);
            return Mono.fromCallable(() -> UserContextHolder.callAs(
                            principal, () -> ApiResponse.ok(catalog.list(UserContextHolder.currentTenantId()))))
                    .subscribeOn(Schedulers.boundedElastic());
        });
    }
}
