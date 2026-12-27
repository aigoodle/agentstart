<script setup lang="ts">
import { Drawer as ShadcnDrawer } from '../../ui/components/Drawer';
import { Button as AsShadcnButton } from '../../ui/shadcn/button';

import { onBeforeUnmount, ref, watch } from 'vue';

import type { AgentStartClient } from '../../client';
import { durationSeconds } from '../types';
import type {
  ConnectorAction,
  ConnectorDefinition,
  ConnectorResult,
} from '../types';
import JsonSchemaForm from '../../ui/components/JsonSchemaForm.vue';
import AudioResult from './AudioResult.vue';

const props = defineProps<{
  open: boolean;
  client: AgentStartClient;
  connector?: ConnectorDefinition;
  action?: ConnectorAction;
  tenantId?: string;
}>();

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
}>();

const args = ref<Record<string, unknown>>({});
const running = ref(false);
const result = ref<ConnectorResult>();
const pollError = ref('');

let revision = 0;
let timer: ReturnType<typeof setTimeout> | undefined;
let originalArgs: Record<string, unknown> = {};
let deadline = 0;
function stop() {
  revision++;
  if (timer) clearTimeout(timer);
  timer = undefined;
  running.value = false;
}
watch(() => `${props.connector?.key.provider}/${props.connector?.key.connectorId}/${props.action?.id}`, () => {
  stop(); args.value = {}; result.value = undefined;
});
watch(() => props.open, open => {
  stop();
  if (open && result.value?.metadata?.pluginTask) accept(result.value, revision);
});
onBeforeUnmount(stop);

function fail(error: unknown) {
  result.value = { success: false, error: { code: 'request_failed',
    message: error instanceof Error ? error.message : '调用失败' } };
  running.value = false;
}
function accept(reply: ConnectorResult, ticket: number) {
  if (ticket !== revision) return;
  result.value = reply;
  const task = reply.metadata?.pluginTask as Record<string, unknown> | undefined;
  const executionId = reply.metadata?.executionId;
  if (!reply.success || !task) { running.value = false; return; }
  if (typeof executionId !== 'string') { fail(new Error('异步任务缺少执行标识')); return; }
  if (Date.now() >= deadline) { fail(new Error('等待已超时，后台视频任务可能仍在生成')); return; }
  running.value = true;
  const next = (task.task as { nextPollAt?: string } | undefined)?.nextPollAt;
  const delay = next ? Math.min(60000, Math.max(1000, Date.parse(next) - Date.now())) : 5000;
  timer = setTimeout(async () => {
    if (ticket !== revision || !props.connector || !props.action) return;
    try {
      const reply = await props.client.connectors.queryTask(props.connector.key.provider,
        props.connector.key.connectorId, props.action.id, { executionId, arguments: originalArgs, pluginTask: task });
      pollError.value = '';
      accept(reply, ticket);
    } catch (error) {
      if (ticket === revision) {
        pollError.value = error instanceof Error ? error.message : '暂时无法查询任务';
        // Query retries are safe; never resubmit a paid generation on polling failure.
        accept(reply, ticket);
      }
    }
  }, Number.isFinite(delay) ? delay : 5000);
}
async function run() {
  if (!props.connector || !props.action || running.value) return;
  stop();
  const ticket = revision;
  originalArgs = JSON.parse(JSON.stringify(args.value));
  pollError.value = '';
  deadline = Date.now() + 3600000;
  running.value = true;
  try {
    // 同步动作按清单时限预留归档时间，避免客户端提前超时导致重复提交。
    const seconds = durationSeconds(props.action.timeout);
    const timeout = seconds && seconds >= 60 ? Math.min(seconds, 3600) * 1000 + 10_000 : undefined;
    const reply = await props.client.connectors.execute(props.connector.key.provider,
      props.connector.key.connectorId, props.action.id, originalArgs, props.tenantId, timeout);
    accept(reply, ticket);
  } catch (error) { if (ticket === revision) fail(error); }
}
</script>

<template>
  <ShadcnDrawer :open="open" class="catd-drawer" width="min(520px, 92vw)" :closable="false"
    :body-style="{ padding: 0, display: 'flex', flexDirection: 'column', minHeight: 0 }"
    @update:open="emit('update:open', $event)">
        <header class="catd-header">
          <div class="catd-header-text">
            <b>测试 · {{ action?.name }}</b>
            <small>{{ connector?.name }}</small>
          </div>
          <AsShadcnButton variant="ghost" class="catd-close" @click="emit('update:open', false)">
            ✕
          </AsShadcnButton>
        </header>

        <main class="catd-main">
          <JsonSchemaForm v-model="args" :schema="action?.inputSchema" :ui-schema="action?.metadata?.uiSchema" :allow-advanced="false" />
          <AsShadcnButton variant="ghost"
            class="catd-run"
            :disabled="running"
            @click="run"
          >
            {{ running ? '执行中…' : '执行 Action' }}
          </AsShadcnButton>
          <p v-if="running && result?.metadata?.pluginTask" role="status">任务执行中，正在等待生成和文件存储完成…关闭面板仅停止前端查询，后台任务会继续。</p>
          <p v-if="pollError" role="alert">{{ pollError }}，正在重试查询。</p>
          <AudioResult
            v-if="open && result?.success && connector?.key.connectorId === 'media.audio'"
            :client="client" :data="result.data"
          />
          <pre
            v-if="result"
            :class="['catd-result', { 'is-bad': !result.success }]"
          >{{ JSON.stringify(result, null, 2) }}</pre>
        </main>

  </ShadcnDrawer>
</template>

<style scoped>
/* -------- 遮罩与抽屉容器 -------- */
.catd-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.35);
  z-index: 1100;
}
.catd-drawer {
  position: absolute;
  right: 0;
  top: 0;
  height: 100%;
  width: min(520px, 92vw);
  display: flex;
  flex-direction: column;
  background: var(--background);
  box-shadow: -6px 0 22px rgba(15, 23, 42, 0.14);
}
.dark .catd-drawer {
  background: #1f1f1f;
}

/* 进出场动画 */
.catd-enter-active,
.catd-leave-active {
  transition: opacity 0.18s ease;
}
.catd-enter-active .catd-drawer,
.catd-leave-active .catd-drawer {
  transition: transform 0.18s ease;
}
.catd-enter-from,
.catd-leave-to {
  opacity: 0;
}
.catd-enter-from .catd-drawer,
.catd-leave-to .catd-drawer {
  transform: translateX(48px);
}

/* -------- 头部 -------- */
.catd-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border);
}
.catd-header-text {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.catd-header-text b {
  font-size: 15px;
  color: var(--foreground);
}
.catd-header-text small {
  font-size: 12px;
  color: var(--muted-foreground);
}
.catd-close {
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 0;
  background: none;
  font-size: 14px;
  color: var(--muted-foreground);
  border-radius: 6px;
  cursor: pointer;
  transition:
    background 0.15s ease,
    color 0.15s ease;
}
.catd-close:hover {
  background: var(--muted);
  color: var(--foreground);
}
.dark .catd-header {
  border-bottom-color: #2d2d2d;
}
.dark .catd-header-text b {
  color: #f3f4f6;
}
.dark .catd-close:hover {
  background: #2d2d2d;
  color: #f3f4f6;
}

/* -------- 主体 -------- */
.catd-main {
  flex: 1;
  overflow: auto;
  padding: 20px;
  display: grid;
  gap: 18px;
  align-content: start;
}

/* -------- 执行按钮 -------- */
.catd-run {
  padding: 10px;
  font-size: 13px;
  font-weight: 600;
  color: #fff;
  background: #6366f1;
  border: 0;
  border-radius: 6px;
  cursor: pointer;
  transition: background 0.15s ease;
}
.catd-run:hover {
  background: #4f46e5;
}
.catd-run:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.dark .catd-run:hover {
  background: #818cf8;
}

/* -------- 执行结果 -------- */
.catd-result {
  margin: 0;
  padding: 12px 14px;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
  color: #166534;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  border-radius: 8px;
  max-height: 340px;
  overflow: auto;
}
.catd-result.is-bad {
  color: #b91c1c;
  background: #fef2f2;
  border-color: #fecaca;
}
.dark .catd-result {
  color: #34d399;
  background: rgba(16, 185, 129, 0.12);
  border-color: rgba(16, 185, 129, 0.3);
}
.dark .catd-result.is-bad {
  color: #fca5a5;
  background: rgba(220, 38, 38, 0.12);
  border-color: rgba(220, 38, 38, 0.3);
}
</style>
