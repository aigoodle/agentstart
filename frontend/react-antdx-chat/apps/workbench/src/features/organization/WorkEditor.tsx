import { useRef, useState } from 'react';
import { Alert, App, AutoComplete, Button, Collapse, Form, Input, InputNumber, Modal, Select, Space, Tag } from 'antd';
import { useOrganization, type Assignment, type AssignmentPreview, type ExecutionMode, type WorkInput } from '@agentstart/sdk/organization';
import { useCommand, useRoutes, useTeam, type WorkSource } from './hooks';
import { departmentPath, executionModes, roomName } from './model';
import { MemberSelect } from './Common';

interface Values extends Assignment {
  title: string;
  taskType: string;
  description?: string;
  executionMode: ExecutionMode;
  timeout?: number;
  remind?: number;
  escalate?: number;
}
function toInput(values: Values) {
  const { title, taskType, description = '', mode, userId, roleId, departmentId, skills } = values;
  const assignment: Assignment = { mode };
  if (mode === 'USER') assignment.userId = userId;
  else {
    assignment.departmentId = departmentId;
    if (mode === 'SMART' || mode === 'ROLE') {
      assignment.roleId = roleId;
      assignment.skills = skills || [];
    }
  }
  return { title: title.trim(), taskType: taskType.trim(), description: description.trim(), assignment };
}
const modes = { USER: '指定成员', DEPARTMENT_LEADER: '部门负责人', ROLE: '按角色', SMART: '智能推荐' };

export default function WorkEditor({ source, close }: { source: WorkSource; close: () => void }) {
  const api = useOrganization();
  const { me, members, departments } = useTeam();
  const { message } = App.useApp();
  const routes = useRoutes();
  const [form] = Form.useForm<Values>();
  const mode = Form.useWatch('mode', form);
  const execution = Form.useWatch('executionMode', form);
  const type = Form.useWatch('taskType', form);
  const save = useCommand();
  const preview = useCommand();
  const [options, setOptions] = useState<AssignmentPreview>();
  const [choice, setChoice] = useState<string>();
  const revision = useRef(0);
  const roles = [...new Set(members.flatMap(m => m.roleIds || []))];
  const initial: Values = {
    userId: source.assignee, title: '', description: '',
    taskType: 'general', mode: 'USER', executionMode: 'HUMAN_ONLY',
  };
  function clearPreview() {
    revision.current++;
    setOptions(undefined);
    setChoice(undefined);
    preview.clear();
  }
  function suggest(useLlm: boolean) {
    clearPreview();
    const version = revision.current;
    void preview.run(version, async () => {
      const values = await form.validateFields().catch(() => null);
      if (!values) return;
      const input = toInput(values);
      const candidates = await api.preview({ ...input, assignment: { ...input.assignment, useLlm } });
      if (version === revision.current) setOptions(candidates);
    });
  }
  function submit(values: Values) {
    const minutes = (n?: number) => n ? n * 60 : undefined;
    const input: WorkInput = {
      ...toInput(values),
      conversationId: source.conversation?.id, messageId: source.message?.id, parentId: source.parent?.id,
      execution: { mode: values.executionMode },
      timeoutSeconds: minutes(values.timeout), remindAfterSeconds: minutes(values.remind), escalateAfterSeconds: minutes(values.escalate),
    };
    if (choice) input.assignment = { ...input.assignment, mode: 'USER', userId: choice };
    void save.run(input, async key => {
      const work = await api.createWork(input, key);
      void message.success('任务已创建');
      close();
      routes.work(work.id);
    });
  }
  return <Modal open width={620} title={source.message ? '消息转为任务' : source.parent ? '新建子任务' : '新建任务'}
    onCancel={close} cancelText="取消" okText="创建任务" onOk={() => form.submit()} confirmLoading={save.busy}
    okButtonProps={{ disabled: preview.busy }} styles={{ body: { maxHeight: '70vh', overflowY: 'auto', paddingRight: 6 } }}>
    <Form form={form} initialValues={initial} layout="vertical" onFinish={submit} onValuesChange={clearPreview} disabled={save.busy}>
      {source.conversation && <div className="org-source">
        <strong>{roomName(source.conversation, me.id, members)}</strong> 会话中将显示任务状态。
        {source.message && <>
          <blockquote>{source.message.text}</blockquote>
          <Button size="small" onClick={() => { form.setFieldValue('description', source.message!.text); clearPreview(); }}>将原文填入说明</Button>
          <p>任务负责人能看到标题和说明。请只保留可共享的内容。</p>
        </>}
      </div>}
      {source.parent && <p>所属任务 {source.parent.title}</p>}
      <Form.Item label="任务标题" name="title" rules={[{ required: true, whitespace: true, message: '请填写任务标题' }]}>
        <Input maxLength={200} placeholder="要交付什么？" />
      </Form.Item>
      <Form.Item label="任务说明" name="description">
        <Input.TextArea autoSize={{ minRows: 3, maxRows: 8 }} maxLength={32000} placeholder={type === 'math.calculate' ? '只填写四则运算表达式，例如 120 * 320' : '提供必要的资料、验收标准和交付要求'} />
      </Form.Item>
      <div className="org-form-row">
        <Form.Item label="任务类型" name="taskType" rules={[{ required: true, whitespace: true, message: '请填写任务类型' }]}>
          <AutoComplete options={['general', 'procurement.compare_quotes', 'work.summary', 'math.calculate'].map(value => ({ value }))} />
        </Form.Item>
        <Form.Item label="指派方式" name="mode">
          <Select options={Object.entries(modes).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
      </div>
      {mode === 'USER' ? <Form.Item label="责任人" name="userId" rules={[{ required: true, message: '请选择责任人' }]}><MemberSelect /></Form.Item>
        : <>
          <div className="org-form-row">
            <Form.Item label="部门" name="departmentId">
              <Select allowClear showSearch={{ optionFilterProp: 'label' }} placeholder={mode === 'DEPARTMENT_LEADER' ? '我的主部门' : '全部部门'}
                options={departments.map(d => ({ value: d.id, label: departmentPath(d.id, departments) }))} />
            </Form.Item>
            {mode !== 'DEPARTMENT_LEADER' && <Form.Item label="角色" name="roleId" rules={[{ required: mode === 'ROLE', message: '请选择角色' }]}>
              <Select allowClear showSearch placeholder="全部角色" options={roles.map(value => ({ value }))} />
            </Form.Item>}
          </div>
          {mode !== 'DEPARTMENT_LEADER' && <Form.Item name="skills" label="期望能力">
            <Select mode="tags" tokenSeparators={['，', ',']} placeholder="输入技能后按回车" maxCount={32} />
          </Form.Item>}
          <Space wrap>
            <Button loading={preview.busy} onClick={() => suggest(false)}>查看候选人</Button>
            {mode === 'SMART' && <Button disabled={preview.busy} onClick={() => suggest(true)}>请模型推荐（可能计费）</Button>}
          </Space>
          <p className="org-help">指定候选人后按你的选择派单。未选择时，服务端按规则指派，无人匹配时等待手动分配。</p>
          {preview.error && <Alert title={preview.error} type="error" />}
          {options && <div className="org-candidates">
            {options.llmStatus === 'UNAVAILABLE' && <p>模型不可用，已显示规则推荐。</p>}
            {options.llmStatus === 'ABSTAIN' && <p>模型没有明确建议，请核对规则结果。</p>}
            {!options.recommendedUserId && <p>推荐依据不足，请手动选择。</p>}
            {options.candidates.map(candidate => <button key={candidate.userId} className="org-line" type="button" aria-pressed={choice === candidate.userId}
              onClick={() => setChoice(choice === candidate.userId ? undefined : candidate.userId)}>
              <strong>{candidate.name}</strong>
              {candidate.userId === options.recommendedUserId && <Tag color="blue">{options.source === 'LLM' ? '模型推荐' : '规则推荐'}</Tag>}
              <span>{candidate.reasons.join('，')}</span>{candidate.userId === choice && <Tag color="green">已选</Tag>}
            </button>)}
          </div>}
        </>}
      <Form.Item label="处理方式" name="executionMode" extra={execution !== 'HUMAN_ONLY' && '须由本人事先授权。自动完成仅适用于计算器核验的表达式和本人近七日交付汇总。'}>
        <Select options={Object.entries(executionModes).map(([value, label]) => ({ value, label }))} />
      </Form.Item>
      <Collapse ghost items={[{ key: 'schedule', label: '提醒、升级与截止时间', children: <div className="org-form-row">
        {['remind', 'escalate', 'timeout'].map((name, i) => <Form.Item key={name} name={name} label={['提醒（分钟）', '升级（分钟）', '截止（分钟）'][i]}>
          <InputNumber precision={0} min={1} max={5256000} placeholder="不限" style={{ width: '100%' }} />
        </Form.Item>)}
      </div> }]} />
      {save.error && <Alert type="error" showIcon title={save.error} />}
    </Form>
  </Modal>;
}
