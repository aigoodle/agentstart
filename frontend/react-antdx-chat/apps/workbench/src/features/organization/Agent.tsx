import { useState } from 'react';
import { Alert, App, Button, Form, Popconfirm, Select, Space, Switch, Tag } from 'antd';
import { PauseCircleOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { useOrganization, useOrganizationSummary, type AgentSettings, type PersonalAgent } from '@agentstart/sdk/organization';
import { useCommand, useResource, useRoutes, useTeam } from './hooks';
import { executionModes, formatDate, inView } from './model';
import { Face, LoadState, RoomHeader, Status } from './Common';

const contributions: Record<string, string> = { HUMAN: '本人交付', AGENT: '智能体交付', HUMAN_REVIEW: '本人复核' };

function Settings({ agent, refresh }: { agent: PersonalAgent; refresh: () => void }) {
  const api = useOrganization();
  const { me, tasks } = useTeam();
  const routes = useRoutes();
  const { message } = App.useApp();
  const [form] = Form.useForm<AgentSettings>();
  const [tags, setTags] = useState<string[]>();
  const mode = Form.useWatch('mode', form);
  const app = Form.useWatch('appId', form);
  const skills = Form.useWatch('skills', form) ?? [];
  const save = useCommand();
  const suggest = useCommand();
  const active = tasks.filter(task => inView(task, 'agent', me.id) || (task.assigneeUserId === me.id && task.status === 'WAITING_REVIEW'));
  const initial = {
    appId: agent.appId || '', mode: agent.mode, taskTypes: agent.taskTypes || [], skills: agent.skills || [],
    publicChat: agent.publicChat, paused: agent.paused, allowCalculator: agent.allowCalculator,
  };
  const current = agent.apps.find(item => item.id === app);
  function update(settings: AgentSettings) {
    const input = { ...settings, appId: settings.appId || '', expectedVersion: agent.version };
    void save.run(input, async () => {
      await api.updateAgent(input);
      void message.success(input.paused ? '授权已暂停' : '授权设置已保存');
      refresh();
    });
  }
  function getSuggestions() {
    void suggest.run(null, async () => setTags((await api.suggestions()).skills));
  }
  return <>
    <RoomHeader view="messages" icon={<Face agent />} title="我的智能体" subtitle={me.displayName}
      extra={<Popconfirm title={agent.paused ? '按已保存的设置恢复授权？' : '暂停自动代办和智能体对话？'}
        description="未保存的编辑将丢弃。" okText={agent.paused ? '恢复' : '暂停'} cancelText="取消"
        onConfirm={() => update({ ...initial, paused: !agent.paused })}>
        <Button size="small" icon={agent.paused ? <PlayCircleOutlined /> : <PauseCircleOutlined />} disabled={save.busy}>{agent.paused ? '恢复授权' : '暂停授权'}</Button>
      </Popconfirm>} />
    <div className="org-scroll">
      <div className="org-document">
        {agent.paused && <Alert type="warning" showIcon title="代办和对话已暂停。恢复授权后，新任务将按保存的设置处理。" />}
        {!!active.length && <section><h3>代办与复核</h3>{active.map(item =>
          <button className="org-line" key={item.id} onClick={() => routes.work(item.id)}><Status status={item.status} />{item.title}</button>)}
        </section>}
        <section>
          <h3>代办授权</h3>
          <Form form={form} layout="vertical" initialValues={initial} disabled={save.busy} onFinish={values => update({ ...values, paused: agent.paused })}>
            <Form.Item label="已发布智能体" name="appId" extra={agent.bindingSource === 'CHANNEL'
              ? '已预选渠道绑定。保存后才启用个人授权。' : current ? '当前绑定版本 ' + (app === agent.appId ? agent.versionId : current.versionId) : '使用代办或开放对话前，请先选择可用的已发布智能体。'}>
              <Select showSearch={{ optionFilterProp: 'label' }} options={[
                { value: '', label: '暂不绑定' },
                ...agent.apps.map(entry => ({ value: entry.id, label: entry.name })),
              ]} />
            </Form.Item>
            <Form.Item name="mode" label="最多允许智能体代办到哪一步" extra="只有授权和任务都允许时才会自动处理。工作流要求的审批仍然有效。">
              <Select options={Object.entries(executionModes).map(([value, label]) => ({ value, label }))} />
            </Form.Item>
            {mode === 'AUTO_LIMITED' && <Alert type="info" showIcon title="可自动完成的任务"
              description="仅限本人指派给自己的近七日已验收工作汇总，或已授权且通过计算器核验的四则运算。其他任务最多生成草稿。" />}
            <Form.Item label="允许代办的任务类型" name="taskTypes" extra="留空表示不限制类型。可输入业务类型标识后按回车。">
              <Select mode="tags" tokenSeparators={[',', '，']} maxCount={32} placeholder="全部任务类型" options={[
                { value: 'math.calculate', label: '四则运算' }, { value: 'work.summary', label: '工作汇总' },
                { value: 'procurement.compare_quotes', label: '采购比价' }, { value: 'general', label: '一般任务' },
              ]} />
            </Form.Item>
            <Form.Item label="允许使用计算器" name="allowCalculator" valuePropName="checked" extra="所选智能体也需要具备计算器工具。"><Switch /></Form.Item>
            <Form.Item label="允许同事发消息或在群里提及我的智能体" name="publicChat" valuePropName="checked" extra="智能体会以自己的身份回答，可能产生模型费用。"><Switch /></Form.Item>
            <h3>对组织公开的能力</h3>
            <Form.Item name="skills" label="能力标签" extra="用于人员推荐。删除不准确的标签，保存后生效。">
              <Select mode="tags" tokenSeparators={['，', ',']} maxCount={32} placeholder="输入能力标签后按回车" />
            </Form.Item>
            <Button size="small" onClick={getSuggestions} loading={suggest.busy}>从我的长期记忆中查找建议</Button>
            {suggest.error && <Alert type="error" title={suggest.error} />}
            {tags && <div className="org-suggestions">
              <p>{tags.length ? '选择适合的标签。只有保存后才会公开。' : '未找到新的能力建议。'}</p>
              <Space wrap>{tags.map(skill => <Tag.CheckableTag key={skill} checked={skills.includes(skill)}
                onChange={checked => form.setFieldValue('skills', checked ? [...skills, skill] : skills.filter(item => item !== skill))}>{skill}</Tag.CheckableTag>)}</Space>
            </div>}
            <div className="org-save">{save.error && <Alert type="error" title={save.error} />}
              <Button type="primary" htmlType="submit" loading={save.busy}>保存授权与能力</Button>
            </div>
          </Form>
        </section>
        <section>
          <h3>近期能力依据</h3>
          {!agent.evidence.length && <p>任务通过发起人验收后，可在此查看交付和工具使用记录。</p>}
          {agent.evidence.map((record, index) => <div className="org-line" key={index}>
            <Tag>{record.source === 'TOOL' ? '工具' : '任务'}</Tag><strong>{record.skill}</strong>
            <span>{contributions[record.contribution] || record.contribution}</span><time>{formatDate(record.createdAt)}</time>
          </div>)}
        </section>
      </div>
    </div>
  </>;
}

export default function Agent() {
  const api = useOrganization();
  const { revision } = useOrganizationSummary();
  const { data, error, reload } = useResource('agent', revision, signal => api.agent(signal));
  return <section className="org-room">{data ? <Settings key={data.version} agent={data} refresh={reload} /> : <LoadState retry={reload} error={error} />}</section>;
}
