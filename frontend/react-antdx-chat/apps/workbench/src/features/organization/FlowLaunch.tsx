import { useState } from 'react';
import { Alert, Button, Checkbox, Modal, Select, Space } from 'antd';
import { useOrganization, type FlowReceipt, type Message } from '@agentstart/sdk/organization';
import { useCommand, useResource, useRoutes } from './hooks';
import { LoadState } from './Common';

const labels = {
  RUNNING: '流程已启动', WAITING: '正在等待处理', SUCCEEDED: '流程已结束',
  FAILED: '流程执行失败，请检查运行记录。', UNCERTAIN: '尚未确认执行结果，请先核对运行记录，避免重复操作。',
};

export default function FlowLaunch({ item, close }: { item: Message; close: () => void }) {
  const api = useOrganization();
  const routes = useRoutes();
  const flows = useResource('flows', 0, signal => api.flows(signal));
  const [app, setApp] = useState<string>();
  const [confirmed, setConfirmed] = useState(false);
  const [receipt, setReceipt] = useState<FlowReceipt>();
  const selected = flows.data?.find(flow => flow.appId === app);
  const command = useCommand();
  function launch() {
    if (!selected || !confirmed || receipt) return;
    const input = { conversationId: item.conversationId, messageId: item.id, workflowId: selected.workflowId };
    void command.run(input, async id => setReceipt(await api.launch(selected.appId, input, id)));
  }
  return <Modal open title="从消息启动流程" cancelText="取消" okText="启动已发布流程" onCancel={close}
    okButtonProps={{ disabled: !selected || !confirmed }} onOk={launch} confirmLoading={command.busy}
    footer={receipt ? <Space><Button onClick={close}>关闭</Button>
      {receipt.workItemId && <Button type="primary" onClick={() => { close(); routes.work(receipt.workItemId!); }}>查看任务</Button>}
    </Space> : undefined}>
    {!flows.data ? <LoadState error={flows.error} retry={flows.reload} /> : receipt
      ? <Alert showIcon type={receipt.status === 'FAILED' ? 'error' : receipt.status === 'UNCERTAIN' ? 'warning' : 'info'}
          title={labels[receipt.status]} description={receipt.runId && '运行编号 ' + receipt.runId} />
      : <Space orientation="vertical" className="org-form-stack" size="middle">
        <Select style={{ width: '100%' }} disabled={command.busy} showSearch={{ optionFilterProp: 'label' }} placeholder="选择流程应用"
          options={flows.data.map(flow => ({ value: flow.appId, label: flow.name }))} onChange={value => { setApp(value); setConfirmed(false); }} />
        {!flows.data.length && <Alert type="info" title="暂无可启动的流程应用。" />}
        <div className="org-source">将送入流程的消息全文<blockquote>{item.text}</blockquote></div>
        <Alert type="warning" showIcon title="将执行真实流程，可能产生费用或调用外部服务。"
          description="同一条消息在同一应用中只会启动一次，再次提交将查询已有记录。" />
        <Checkbox disabled={!selected || command.busy} checked={confirmed} onChange={event => setConfirmed(event.target.checked)}>
          已核对消息内容，允许将全文交给所选流程执行
        </Checkbox>
        {command.error && <Alert type="error" title={command.error} />}
      </Space>}
  </Modal>;
}
