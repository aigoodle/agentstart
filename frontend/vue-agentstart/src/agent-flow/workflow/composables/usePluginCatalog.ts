import { computed, inject, provide, ref, shallowRef, type InjectionKey } from 'vue';
import {
  createAgentStartClient,
  type AgentStartClient,
  type WorkflowPluginNode,
} from '../../../client';
import { useAgentStartClient } from '../../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../../config';
import { actionsForCanvas, legacyPluginEntries } from '../utils/plugin_nodes';

async function discover(client: AgentStartClient) {
  if (client.workflows?.listPluginNodes) {
    try {
      return await client.workflows.listPluginNodes();
    } catch (cause) {
      // 仅旧接口不存在时降级。鉴权失败或服务异常不能触发全量发现。
      if ((cause as { status?: number })?.status !== 404) throw cause;
    }
  }
  return legacyPluginEntries(await client.connectors.list());
}

function createCatalog(nested = false) {
  const config = useAgentStartConfig();
  const client =
    useAgentStartClient() ??
    createAgentStartClient({
      baseUrl: config.apiBase ?? '/api',
      headers: () => mergeAgentStartHeaders(config.headers),
    });
  const snapshot = shallowRef<WorkflowPluginNode[]>();
  const entries = computed(() => actionsForCanvas(snapshot.value ?? [], nested));
  const error = ref('');
  let pending: Promise<void> | undefined;

  function load(refresh = false) {
    if (pending) return pending;
    if (snapshot.value && !refresh) return Promise.resolve();
    pending = discover(client)
      .then((items) => {
        snapshot.value = items;
        error.value = '';
      })
      .catch(() => {
        snapshot.value = undefined;
        error.value = '插件节点加载失败，请检查插件中心或重新打开节点面板。';
      })
      .finally(() => {
        pending = undefined;
      });
    return pending;
  }
  return { client, entries, error, load };
}

// 目录生命周期与当前设计器一致，避免跨租户共享缓存。
const key: InjectionKey<ReturnType<typeof createCatalog>> = Symbol('workflowPluginCatalog');

export function providePluginCatalog(nested = false) {
  const catalog = createCatalog(nested);
  provide(key, catalog);
  return catalog;
}

export function usePluginCatalog(nested = false) {
  return inject(key, () => createCatalog(nested), true);
}
