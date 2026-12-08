import { TextGenerationContext } from '../platform/text-generation';
import { generateWorkspaceText } from '../lib/provider';
import { useOperationHistory, removeOperation } from '../platform/operation-history';
import { useWorkspaceNavigation } from '../platform/navigation';
import type { WorkspaceTask } from '../platform/workspace';
import type { ReactNode } from 'react';
import { useWorkbench } from '../lib/useWorkbench';
import { useTaskServices } from '../modules/chat';
import { workspaceRegistry } from './registry';
import { WorkspaceServicesContext } from '../platform/services';

/** Composition root: replace repository adapters here, never inside business pages. */
export default function WorkspaceServicesProvider({ children }: { children: ReactNode }) {
  const workspace = useWorkbench();
  const tasks = useTaskServices();
  const { records } = useOperationHistory();
  const { navigate, location } = useWorkspaceNavigation();
  const merged: WorkspaceTask[] = [...records.map(record => ({ key: record.id, storageKey: record.id, label: record.title,
    kind: 'operation' as const, updatedAt: record.updatedAt, status: record.status,
    group: workspaceRegistry.findPage(record.pageId)?.label ?? record.moduleId })), ...tasks.tasks].sort((a, b) => (b.updatedAt ?? 0) - (a.updatedAt ?? 0));
  return <TextGenerationContext.Provider value={generateWorkspaceText}><WorkspaceServicesContext.Provider value={{ ...tasks,
    tasks: merged,
    activeTask: location.path === '/tasks/record' ? location.search.get('id') ?? undefined : location.search.get('record') ?? tasks.activeTask,
    onTask: key => key.startsWith('operation-') ? navigate('conversation', { record: key }) : tasks.onTask(key),
    onDeleteTask: key => key.startsWith('operation-') ? removeOperation(key) : tasks.onDeleteTask(key), templates: workspaceRegistry.templates, workspace }}>
    {children}
  </WorkspaceServicesContext.Provider></TextGenerationContext.Provider>;
}
