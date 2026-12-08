import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import type { WorkspaceServices } from '@agentstart/sdk/workspace';
import { useAgentSession } from './session';

/** Public adapter: other business pages see task capabilities, never SDK internals. */
export function useTaskServices(): Pick<WorkspaceServices,
  'tasks' | 'activeTask' | 'requesting' | 'onTask' | 'onNew' | 'onTemplate' | 'onDeleteTask'> {
  const session = useAgentSession();
  const { navigate } = useWorkspaceNavigation();
  const start = (draft: string) => {
    if (session.messages.length) session.newConversation();
    session.setDraft(draft);
    navigate('chat');
  };
  return {
    tasks: session.conversations.map(task => ({
      key: String(task.key),
      storageKey: session.resolveConversationId(String(task.key)),
      label: typeof task.label === 'string' ? task.label : '未命名任务',
      kind: 'chat' as const,
      updatedAt: session.conversationUpdatedAt[String(task.key)] ?? 0,
      group: typeof task.group === 'string' ? task.group : undefined,
    })),
    activeTask: session.curConversation,
    requesting: session.isRequesting,
    onNew: () => start(''),
    onTemplate: start,
    onTask: key => {
      session.setCurConversation(key);
      session.setDraft('');
      navigate('conversation', { task: session.resolveConversationId(key) });
    },
    onDeleteTask: key => { void session.deleteConversation(key); },
  };
}
