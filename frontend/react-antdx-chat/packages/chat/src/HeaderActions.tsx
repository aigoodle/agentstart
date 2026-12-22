import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { FileDoneOutlined } from '@ant-design/icons';
import { Button, message } from 'antd';
import { useWorkspaceServices } from '@agentstart/sdk/services';
import { useAgentSession } from './session';

export default function ChatHeaderActions() {
  const { messages, curConversation, resolveConversationId } = useAgentSession();
  const { workspace, tasks } = useWorkspaceServices();
  const lastAnswer = [...messages].reverse().find(item =>
    item.message.role === 'assistant' && !['loading', 'updating', 'error'].includes(item.status),
  );
  const { location } = useWorkspaceNavigation();
  if (location.search.has('record')) return null;
  if (!lastAnswer) return null;
  const save = () => {
    const raw = lastAnswer.message.content;
    const content = typeof raw === 'string' ? raw : (raw as { text?: string } | undefined)?.text || '';
    if (!content.trim()) { void message.info('当前回答没有可保存的内容。'); return; }
    try {
      workspace.saveArtifact({
        title: tasks.find(task => task.key === curConversation)?.label || content.replace(/[#*`]/g, '').slice(0, 32),
        content,
        conversationKey: resolveConversationId(curConversation),
      });
      void message.success('已保存到成果库');
    } catch { void message.error('无法保存，请检查浏览器存储空间或隐私设置。'); }
  };
  return <Button aria-label="保存成果" title="保存成果" icon={<FileDoneOutlined />} onClick={save}><span className="heading-action-label">保存成果</span></Button>;
}
