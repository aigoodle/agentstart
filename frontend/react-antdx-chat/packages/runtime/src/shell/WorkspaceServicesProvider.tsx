import type { TextGenerator } from '@agentstart/sdk/text-generation';
import { TextGenerationContext } from '@agentstart/sdk/text-generation';
import { generateWorkspaceText } from '@agentstart/client/provider';
import { useOperationHistory, removeOperation } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import type { WorkspaceTask } from '@agentstart/sdk/workspace';
import type { ReactNode } from 'react';
import { useWorkbench } from '@agentstart/client/useWorkbench';
import { useTaskServices } from '@agentstart/chat';
import { useWorkspaceRuntime } from './registry';
import { useOrganizationClient } from '@agentstart/client/organization';
import { OrganizationContext } from '@agentstart/sdk/organization';
import { WorkspaceServicesContext } from '@agentstart/sdk/services';

/** Composition root: replace repository adapters here, never inside business pages. */
export default function WorkspaceServicesProvider({ children, generateText = generateWorkspaceText }: { children: ReactNode; generateText?: TextGenerator }) {
    const { workspaceRegistry } = useWorkspaceRuntime();
  const organization = useOrganizationClient(Boolean(workspaceRegistry.findPage('organization')));
  const workspace = useWorkbench();
  const tasks = useTaskServices();
  const { records } = useOperationHistory();
  const { navigate, location } = useWorkspaceNavigation();
  const merged: WorkspaceTask[] = [...records.map(record => ({ key: record.id, storageKey: record.id, label: record.title,
    kind: 'operation' as const, updatedAt: record.updatedAt, status: record.status,
    group: workspaceRegistry.findPage(record.pageId)?.label ?? record.moduleId })), ...tasks.tasks].sort((a, b) => (b.updatedAt ?? 0) - (a.updatedAt ?? 0));
  return <TextGenerationContext.Provider value={generateText}><WorkspaceServicesContext.Provider value={{ ...tasks,
    tasks: merged,
    activeTask: location.path === '/tasks/record' ? location.search.get('id') ?? undefined : location.search.get('record') ?? tasks.activeTask,
    onTask: key => key.startsWith('operation-') ? navigate('conversation', { record: key }) : tasks.onTask(key),
    onDeleteTask: key => key.startsWith('operation-') ? removeOperation(key) : tasks.onDeleteTask(key), templates: workspaceRegistry.templates, workspace }}>
    <OrganizationContext.Provider value={organization}>{children}</OrganizationContext.Provider>
  </WorkspaceServicesContext.Provider></TextGenerationContext.Provider>;
}
