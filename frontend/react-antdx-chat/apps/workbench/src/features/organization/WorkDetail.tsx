import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, App, Button, Collapse, Form, Input, Modal, Space, Tag, Timeline } from 'antd';
import { ArrowLeftOutlined, MessageOutlined, PlusOutlined } from '@ant-design/icons';
import { useOrganization, useOrganizationSummary, type WorkAction, type WorkItem } from '@agentstart/sdk/organization';
import { InteractionFields, submissionValues, type InputSchema } from '@agentstart/chat/components';
import { errorText, useCommand, useResource, useRoutes, useTeam } from './hooks';
import { actions, closed, deliveryDraft, executionModes, formatDate, formatDelivery, memberName, parseResult, resultText, taskDescription } from './model';
import { LoadState, MemberSelect, RoomHeader, Status } from './Common';

const explanation: Record<WorkAction, string> = {
  CLAIM: '接单后任务进入处理中。',
  TAKEOVER: '接管后由你继续处理，当前智能体的后续结果将不再写入。',
  SUBMIT: '请核对处理结果。提交后任务将结束，关联的流程会依据结果继续。',
  CONFIRM: '请核对即将提交的方案。确认后，关联的流程会依据该版本继续。',
  RETURN: '说明需要补充的资料或修改要求。',
  REJECT: '拒绝将结束这项任务，关联的流程将收到拒绝结果。',
  REASSIGN: '选择新的责任人。当前处理权限和执行轮次将失效。',
  CANCEL: '取消后将停止处理，已发生的操作仍保留记录。',
  RETRY: '再次请求处理可能产生模型调用费用。',
  ACCEPT: '验收后会记录任务的交付证据，用于后续人员推荐。',
};
const primary = ['CONFIRM', 'SUBMIT', 'ACCEPT'];
const danger = ['REJECT', 'CANCEL'];

function Decision({ task, action, text, close, refresh }: {
  task: WorkItem; action: WorkAction; text: string; close: () => void; refresh: () => void;
}) {
  const api = useOrganization();
  const [reason, setReason] = useState('');
  const [next, setNext] = useState<string>();
  const command = useCommand();
  const { message } = App.useApp();
  const result = action === 'SUBMIT' || action === 'CONFIRM';
  const required = action === 'RETURN' || action === 'REJECT';
  const confirm = () => {
    const input = {
      action, reason: reason.trim() || undefined, assigneeUserId: next,
      expectedVersion: task.version, assignmentRevision: task.assignmentRevision,
    };
    void command.run({ ...input, text }, async id => {
      await api.decide(task.id, { ...input, result: result ? parseResult(text, task.resultSchema) : undefined }, id);
      void message.success({ content: actions[action] + '成功', duration: 1.4 });
      close();
      refresh();
    });
  };
  return <Modal open title={actions[action]} okText={actions[action]} cancelText="返回" onCancel={close}
    onOk={confirm} confirmLoading={command.busy} okButtonProps={{ danger: danger.includes(action),
      disabled: (required && !reason.trim()) || (action === 'REASSIGN' && !next) }}>
    <Space orientation="vertical" className="org-form-stack" size="middle">
      <strong>{task.title}</strong>
      <span>{explanation[action]}</span>
      {result && <pre className="org-result">{formatDelivery(text, task.resultSchema)}</pre>}
      {action === 'REASSIGN' && <MemberSelect placeholder="选择新的责任人" value={next} exclude={[task.assigneeUserId || '']} onChange={id => setNext(id as string)} />}
      {['RETURN', 'REJECT', 'REASSIGN', 'CANCEL', 'ACCEPT', 'RETRY'].includes(action) &&
        <Input.TextArea value={reason} autoSize={{ minRows: 3, maxRows: 6 }} maxLength={1000}
          placeholder={required ? '填写原因（必填）' : '补充说明（选填）'} onChange={event => setReason(event.target.value)} />}
      {command.error && <Alert showIcon type="error" title={command.error} />}
    </Space>
  </Modal>;
}

/** Use the shared workflow field renderer without any public-form access token. */
function DeliveryFields({ schema, initial, change, flush }: {
  schema: InputSchema; initial: Record<string, unknown>; change(value: string): void; flush(): void;
}) {
  const plainText = schema.properties?.text;
  const fields = plainText?.type === 'string' && !plainText.enum ? {
    ...schema, properties: { ...schema.properties, text: { ...plainText, title: plainText.title || '方案内容', 'x-component': 'textarea' } },
  } : schema;
  return <Form layout="vertical" initialValues={initial} onBlur={flush}
    onValuesChange={(_changed, values) => {
      // Preserve values outside the generated controls when editing an existing draft.
      const all = { ...initial, ...values };
      try { change(JSON.stringify(submissionValues(schema, all))); }
      catch { change(JSON.stringify(all)); }
    }}>
    <InteractionFields schema={fields} />
  </Form>;
}

function WorkBody({ task, refresh }: { task: WorkItem; refresh: () => void }) {
  const api = useOrganization();
  const { members, conversations, tasks, create } = useTeam();
  const routes = useRoutes();
  const [raw, setRaw] = useState(false);
  const [action, setAction] = useState<WorkAction>();
  const [edited, setEdited] = useState<string>();
  const [saved, setSaved] = useState<string>();
  const [error, setError] = useState('');
  const pending = useRef(Promise.resolve());
  const latestSave = useRef<string | undefined>(undefined);
  const source = conversations.find(c => c.id === task.conversationId);
  const children = tasks.filter(t => t.parentId === task.id);
  const description = taskDescription(task.description, !!task.runId);
  const related = task.runId ? tasks.filter(t => t.runId === task.runId && t.id !== task.id) : [];
  const allowed = (Object.keys(actions) as WorkAction[]).filter(name => task.allowedActions?.includes(name));
  const canEdit = allowed.includes('SUBMIT') || allowed.includes('CONFIRM');
  const text = edited ?? deliveryDraft(task);
  const dirty = edited != null && saved !== edited;
  const structured = !!task.resultSchema && !!Object.keys(task.resultSchema).length;
  const schema = task.resultSchema as InputSchema | undefined;
  const hasFields = !!schema?.properties && !!Object.keys(schema.properties).length;
  let values: Record<string, unknown> | undefined;
  try {
    const object = JSON.parse(text || '{}');
    if (object && !Array.isArray(object) && typeof object === 'object') values = object;
  } catch { /* Preserve an incomplete JSON draft in the raw editor. */ }
  const change = (value: string) => { setEdited(value); setError(''); };
  const flush = () => { if (dirty) persist(text); };
  const persist = useCallback((content: string) => {
    if (latestSave.current === content) return;
    latestSave.current = content;
    pending.current = pending.current.then(async () => {
      try {
        await api.draft(task.id, { expectedVersion: task.version, assignmentRevision: task.assignmentRevision, draft: content });
        setSaved(content);
        setError('');
      } catch (failure) {
        if (latestSave.current === content) {
          latestSave.current = undefined;
          setError(errorText(failure));
        }
      }
    });
  }, [api, task.id, task.version, task.assignmentRevision]);
  useEffect(() => {
    if (!canEdit || !dirty || error) return;
    const timer = window.setTimeout(() => persist(text), 550);
    return () => window.clearTimeout(timer);
  }, [text, canEdit, dirty, error, persist]);
  return <>
    <RoomHeader title={task.title} view="inbox" extra={<Status status={task.status} />} />
    <div className="org-scroll">
      <article className="org-document">
        <Space wrap>
          {source && <Button icon={<MessageOutlined />} size="small" onClick={() => routes.room(source.id, task.messageId)}>返回来源会话</Button>}
          {task.parentId && <Button size="small" onClick={() => routes.work(task.parentId!)}>查看上级任务</Button>}
          {!closed(task) && !task.parentId && <Button icon={<PlusOutlined />} size="small" onClick={() => create({ parent: task })}>新建子任务</Button>}
          {task.acceptedAt && <Tag color="green">已验收</Tag>}
        </Space>
        <dl className="org-facts">
          <dt>发起人</dt><dd>{task.requesterName || memberName(task.requesterUserId, members)}</dd>
          <dt>责任人</dt><dd>{task.assigneeName || memberName(task.assigneeUserId, members)}</dd>
          <dt>处理方式</dt><dd>{executionModes[task.executionMode]}</dd>
          <dt>任务类型</dt><dd>{task.taskType}</dd>
          <dt>截止时间</dt><dd>{formatDate(task.dueAt) || '不限'}</dd>
          {task.runId && <><dt>流程运行</dt><dd>{task.runId} {task.nodeId}</dd></>}
          {task.agentRunId && <><dt>智能体运行</dt><dd>{task.agentRunId}</dd></>}
        </dl>
        {description.text && <section><h3>任务说明</h3><p className="org-prose">{description.text}</p>
          {description.sourceId && !related.some(t => t.id === description.sourceId) && <p>来源任务 {description.sourceId}</p>}
        </section>}
        {task.result && <section><h3>处理结果</h3><pre className="org-result">{resultText(task)}</pre></section>}
        {canEdit && <section>
          <div className="org-section-title">
            <h3><label htmlFor="org-draft">{task.status === 'WAITING_REVIEW' ? '复核智能体方案' : '填写处理结果'}</label></h3>
            <span aria-live="polite">{dirty ? '草稿未保存' : saved != null ? '已保存到服务器' : '草稿自动保存'}</span>
          </div>
          {hasFields && <Button type="link" size="small" disabled={!values} onClick={() => setRaw(!raw)}>{raw ? '切换到表单' : '编辑 JSON'}</Button>}
          {hasFields && values && !raw
            ? <DeliveryFields schema={schema!} initial={values} change={change} flush={flush} />
            : <>
              {structured && <Collapse size="small" items={[{ key: 'schema', label: '查看流程要求的 JSON 格式',
                children: <pre className="org-result">{JSON.stringify(task.resultSchema, null, 2)}</pre> }]} />}
              <Input.TextArea id="org-draft" autoSize={{ minRows: 5, maxRows: 16 }} value={text} maxLength={64000}
                placeholder={structured ? '按流程要求填写 JSON 对象' : '填写处理方案及依据'}
                onChange={event => change(event.target.value)} onBlur={flush} />
            </>}
          {error && <Alert title={error} type="error" action={<Button size="small" onClick={() => persist(text)}>重试保存</Button>} />}
        </section>}
        {!!allowed.length && <Space wrap>{allowed.map(name => <Button key={name} type={primary.includes(name) ? 'primary' : 'default'}
          danger={danger.includes(name)} disabled={(name === 'SUBMIT' || name === 'CONFIRM') && !text.trim()}
          onClick={() => setAction(name)}>{actions[name]}</Button>)}</Space>}
        {!!related.length && <section><h3>同一流程中的其他任务</h3>
          {related.map(item => <button className="org-line" key={item.id} onClick={() => routes.work(item.id)}>
            <Status status={item.status} /><strong>{item.title}</strong>
            <span>{item.assigneeName || memberName(item.assigneeUserId, members)}</span>
          </button>)}
        </section>}
        {!!children.length && <section><h3>子任务</h3>{children.map(child => <button className="org-line" key={child.id} onClick={() => routes.work(child.id)}>
          <Status status={child.status} />{child.title}</button>)}</section>}
        {!!task.events?.length && <section>
          <h3>协作记录</h3>
          <Timeline items={task.events.map(event => ({ key: event.id, content:
            <div><strong>{event.actorName || event.actorId}</strong> <time>{formatDate(event.createdAt)}</time>
              <p className="org-prose">{event.text || actions[event.action as WorkAction] || event.action}</p>
            </div> }))} />
        </section>}
      </article>
    </div>
    {action && <Decision task={task} action={action} text={text} close={() => setAction(undefined)} refresh={refresh} />}
  </>;
}

export default function WorkDetail({ id }: { id: string }) {
  const api = useOrganization();
  const routes = useRoutes();
  const { revision } = useOrganizationSummary();
  const { data, error, reload } = useResource(id, revision, signal => api.work(id, signal));
  return <section className="org-room">
    {!data ? <LoadState error={error} retry={reload}>{error && <Button icon={<ArrowLeftOutlined />} onClick={() => routes.view('inbox')}>返回待办列表</Button>}</LoadState>
      : <WorkBody key={data.version + '/' + data.assignmentRevision} task={data} refresh={reload} />}
  </section>;
}
