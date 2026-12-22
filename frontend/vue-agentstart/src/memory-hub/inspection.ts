import { ref, shallowRef, watchEffect } from 'vue';
import type { MemoryEntry, MemoryIssue, MemoryView } from '../client/memory';

export const views: Record<MemoryView, string> = {
  ALL: '全部记忆', SHORT_TERM: '短期记忆', LONG_TERM: '长期记忆', CONVERSATION: '会话原文', REVIEW: '待核对',
};

export const issues: Record<MemoryIssue, string> = {
  EMPTY_CONTENT: '内容为空', NO_EXPIRY: '缺少到期时间', NO_APP: '缺少来源应用',
  NO_SOURCE: '缺少来源会话', SOURCE_NOT_FOUND: '未匹配到会话原文',
};

const roles: Record<string, string> = {
  USER: '用户', ASSISTANT: '助手', SYSTEM: '系统', TOOL: '工具', FACT: '事实', SUMMARY: '摘要',
};

export function kind(item: MemoryEntry) {
  if (item.notebook) return item.notebook === 'MEMORY.md' ? '智能体笔记' : '每日记录';
  return roles[item.role] ?? item.role;
}

const formatter = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
});

export function date(value?: string | null) {
  return value ? formatter.format(new Date(value)) : '—';
}

// Abort when the owner, page or filter changes. A host-supplied adapter may ignore
// the signal, so also discard any response that arrives after cleanup.
export function useInspection<T>(fetch: (signal: AbortSignal) => Promise<T>) {
  const data = shallowRef<T>();
  const error = ref('');
  const busy = ref(false);
  const version = ref(0);
  const reload = () => { version.value++; };
  watchEffect(async (onCleanup) => {
    void version.value;
    const controller = new AbortController();
    const { signal } = controller;
    onCleanup(() => controller.abort());
    busy.value = true;
    error.value = '';
    data.value = undefined;
    try {
      const value = await fetch(signal);
      if (!signal.aborted) data.value = value;
    } catch (reason) {
      if (signal.aborted) return;
      const failure = reason as { status?: number; message?: string };
      if (failure?.status === 403) error.value = '仅租户管理员可查看用户记忆。';
      else if (failure?.status === 404) error.value = '当前服务未提供记忆查询接口，请检查服务版本和存储配置。';
      else if (failure?.status === 401) error.value = '登录已失效，请重新登录。';
      else error.value = failure?.status && failure.message ? failure.message : '无法读取记忆，请检查服务连接后重试。';
    } finally {
      if (!signal.aborted) busy.value = false;
    }
  });
  return { data, error, busy, reload };
}
