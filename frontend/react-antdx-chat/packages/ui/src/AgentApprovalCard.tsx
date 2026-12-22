import { SafetyCertificateOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import type { AgentApprovalRequiredEvent } from '@agentstart/client/provider';

export default function AgentApprovalCard({
  approval,
  loading,
  onDecision,
}: {
  approval: AgentApprovalRequiredEvent | null;
  loading: boolean;
  onDecision: (decision: 'APPROVE' | 'DENY') => void;
}) {
  if (!approval) return null;
  return (
    <section aria-label="确认工具调用" className="mx-auto mb-3 w-full max-w-[940px] rounded-2xl border border-[var(--ws-control-line)] bg-[var(--ws-surface)] p-4 text-sm text-[var(--ws-text)]">
      <div className="flex items-center gap-2 font-semibold">
        <SafetyCertificateOutlined className="text-base text-amber-600 dark:text-amber-400" />
        <span className="min-w-0 break-all">Agent 请求执行工具：{approval.toolName}</span>
      </div>
      <pre className="my-3 max-h-28 overflow-auto whitespace-pre-wrap break-all rounded-lg bg-[var(--ws-inset)] p-3 text-xs leading-5">
        {approval.toolInput}
      </pre>
      <div className="flex flex-wrap justify-end gap-2">
        <Button disabled={loading} onClick={() => onDecision('DENY')}>拒绝</Button>
        <Button type="primary" loading={loading} onClick={() => onDecision('APPROVE')}>批准并继续</Button>
      </div>
    </section>
  );
}
