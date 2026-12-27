<script setup lang="ts">
/**
 * Drawer-embedded FlowDesigner glue — used by {@code AppDesignDrawer} to slot
 * a visual-workflow canvas into the "编排" tab for workflow / chatflow apps.
 *
 * Handles:
 *   • Register the {@code FlowDesigner} instance up to the drawer via the
 *     {@code registerDesigner} callback (drawer uses it for {@code getFlowInfo}
 *     / {@code reloadGraph} on save).
 *   • Watch {@code initialGraphJson} — the drawer often opens synchronously
 *     and only later awaits the saved draft; a one-shot mount hook would lock
 *     the canvas on the 3-node seed. Reloading on every meaningful change
 *     keeps the async load path correct.
 *   • Legacy graph shape upgrade — designer used to save lowercase
 *     kebab-case type names ({@code condition}, {@code user-input}); backend
 *     now standardises on UPPER_SNAKE (matching {@code NodeType}). The
 *     upgrade table maps the old names on load so existing saves still render.
 *   • Node config panel on the right — the standalone /agent-flow view has
 *     the same layout, we mirror it here.
 */
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, shallowRef, watch } from 'vue';
import { openInvocationKey } from '../../agent-flow/workflow/utils/invocation';
import { providePluginCatalog } from '../../agent-flow/workflow/composables/usePluginCatalog';
import { readDraftGraph } from '../../agent-flow/workflow/utils/draftGraph';

import FlowDesigner from '../../agent-flow/workflow/FlowDesigner.vue';
import NodeConfigCard from '../../agent-flow/workflow/NodeConfigCard.vue';

interface Props {
  flowId?: string;
  nested?: boolean;
  readonly?: boolean;
  initialGraphJson?: string;
  registerDesigner: (inst: any) => void;
  /**
   * Owning app id — forwarded to {@code <FlowDesigner :app-id>} so the
   * component's own top-bar 保存草稿 / 发布 buttons include it in their
   * BackendAdapter payloads. Missing appId turns those buttons into no-ops
   * with an inline error message rather than posting an orphaned row.
   */
  appId?: string;
  /**
   * Raw app mode ({@code 'workflow'} | {@code 'chatflow'} | others). Forwarded
   * up to {@link FlowDesigner} as {@code mode="WORKFLOW"} / {@code "CHATFLOW"}
   * so its {@code initGraph()} seeds the correct 3-node default — workflow
   * ends with a plain 结束 (END), chatflow ends with 直接回复 (ANSWER).
   * Missing / unknown mode defaults to {@code "WORKFLOW"}.
   */
  appMode?: string;
  workflowOptionsLoader?: () => Promise<Array<{
    appId: string;
    workflowId: string;
    name: string;
    icon?: string;
    iconBackground?: string;
    inputVariables?: Array<Record<string, unknown>>;
  }>>;
}
const props = defineProps<Props>();
providePluginCatalog(props.nested);
const emit = defineEmits<{ graphChange: [graph: any] }>();

const designerMode = computed(() => {
  const m = (props.appMode ?? '').toLowerCase();
  if (m === 'chatflow') return 'CHATFLOW';
  return 'WORKFLOW';
});

const designerRef = shallowRef<any>(null);
provide(openInvocationKey, (action, index) => designerRef.value?.openInvocation(action, index));
const selectedNode = ref<any>(null);

function onNodeClick(node: any) {
  if (props.nested && node.type === 'START') return;
  selectedNode.value = node;
  if (props.nested) nextTick(() => designerRef.value?.focusNode?.(node.id));
}
function onNodeDelete() {
  selectedNode.value = null;
}
function onCloseConfig() {
  const hadSelection = !!selectedNode.value;
  selectedNode.value = null;
  if (props.nested && hadSelection) designerRef.value?.fitGraph?.();
}
function onConfigDataChange({ nodeId, data }: { nodeId: string; data: any }) {
  designerRef.value?.patchNodeData?.(nodeId, data, true);
}

const loadError = ref(false);

function loadGraph(json?: string) {
  if (!designerRef.value) return;
  selectedNode.value = null;
  try {
    designerRef.value.reloadGraph(json ? readDraftGraph(json) : null);
    loadError.value = false;
    props.registerDesigner(designerRef.value);
  } catch {
    // A malformed existing graph must never be replaced by the three-node seed.
    loadError.value = true;
    props.registerDesigner(null);
  }
}

onMounted(() => loadGraph(props.initialGraphJson));
onBeforeUnmount(() => props.registerDesigner(null));
watch(() => props.initialGraphJson, json => {
  // Ignore temporary empty props while a host fetches another draft.
  if (json) loadGraph(json);
});
</script>

<template>
  <div class="drawer-flow-host">
    <div v-if="loadError" role="alert">草稿无法加载，已暂停保存和发布。请重新打开应用或检查流程数据。</div>
    <div v-show="!loadError" class="drawer-flow-canvas">
      <FlowDesigner
        ref="designerRef"
        :flow-id="flowId"
        :nested="nested"
        :readonly="readonly"
        @graph-change="emit('graphChange', $event)"
        :mode="designerMode"
        :app-id="appId"
        :embedded="true"
        class="drawer-flow-fill"
        @node-click="onNodeClick"
        @node-delete="onNodeDelete"
        @clear-selection="onCloseConfig"
      />
    </div>
    <div v-if="selectedNode" class="drawer-flow-panel">
      <NodeConfigCard
        :select-node="selectedNode"
        :main-data="{ appId }"
        :workflow-options-loader="workflowOptionsLoader"
        @on-close="onCloseConfig"
        @append-agent="designerRef?.appendAgent?.($event)"
        @data-change="onConfigDataChange"
      />
    </div>
  </div>
</template>

<style scoped>
.drawer-flow-host {
  container: flow-editor / inline-size;
  position: relative;
  display: flex;
  width: 100%;
  height: 100%;
  min-height: 0;
}
.drawer-flow-canvas {
  flex: 1;
  min-width: 0;
  min-height: 0;
  height: 100%;
  position: relative;
}
.drawer-flow-fill {
  width: 100%;
  height: 100%;
}
.drawer-flow-panel {
  flex: none;
  box-sizing: border-box;
  max-width: calc(100% - 240px);
  border-left: 1px solid var(--border);
  background: var(--background);
  min-height: 0;
}

/* 窄屏下覆盖画布，避免打开或恢复较宽的面板时把 Vue Flow 挤到零宽。 */
@container flow-editor (max-width: 660px) {
  .drawer-flow-canvas {
    isolation: isolate;
  }
  .drawer-flow-panel {
    position: absolute;
    inset: 0 0 0 auto;
    z-index: 1;
    max-width: 100%;
  }
}
</style>
