import { useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Form, Input, InputNumber, Radio, Select, Skeleton, Space, Tag, Typography, theme } from 'antd';
import XMarkdown from '@ant-design/x-markdown';
import { requestHumanInteraction } from '@agentstart/client/provider';
import { ARTIFACT_MEDIA_COMPONENTS } from '@agentstart/ui/ArtifactMedia';
import { continuation, decisionLabel, isApprovalField, parseHumanInput, schemaDefaults, submissionValues, validateField } from './human-input-model';
import type { HumanInteraction, HumanSubmission, InputSchema } from './human-input-model';

function Description({ text }: { text?: string }) {
  if (!text) return null;
  let display = text;
  try { display = JSON.stringify(JSON.parse(text), null, 2); } catch { /* ordinary prose */ }
  return <div style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', maxHeight: 240, overflow: 'auto', marginBottom: 12 }}>{display}</div>;
}

function Fields({ schema, path = [] }: { schema: InputSchema; path?: string[] }) {
  return Object.entries(schema.properties || {}).map(([key, field]) => {
    const name = [...path, key];
    const title = field.title || key;
    if (field.type === 'object' && field.properties) return <fieldset key={key} style={{ border: 0, padding: 0, minWidth: 0 }}><legend>{title}</legend><Description text={field.description} /><Fields schema={field} path={name} /></fieldset>;
    const approval = isApprovalField(field);
    let control;
    if (approval) control = <Radio.Group aria-label={title} optionType="button" options={field.enum!.map(value => ({ label: decisionLabel(value), value }))} />;
    else if (field.enum) control = <Select allowClear options={field.enum.map((value, index) => ({ label: (field['x-enum-labels'] as string[] | undefined)?.[index] || decisionLabel(value), value }))} placeholder="请选择" />;
    else if (field.type === 'boolean') control = <Radio.Group options={[{ label: '是', value: true }, { label: '否', value: false }]} />;
    else if (field.type === 'integer' || field.type === 'number') control = <InputNumber style={{ width: '100%' }} min={field.minimum} max={field.maximum} step={field.type === 'integer' ? 1 : undefined} />;
    else if (field.type === 'object' || field.type === 'array') control = <Input.TextArea autoSize={{ minRows: 3, maxRows: 10 }} placeholder={field.type === 'array' ? '请输入 JSON 数组，如 ["选项"]' : '请输入 JSON 对象'} />;
    else if (field['x-component'] === 'textarea' || field.format === 'textarea') control = <Input.TextArea autoSize={{ minRows: 3, maxRows: 10 }} />;
    else control = <Input type={field.format === 'date' ? 'date' : field.format === 'date-time' ? 'datetime-local' : field.format === 'email' ? 'email' : 'text'} />;
    return <div key={key} style={{ minWidth: 0 }}>
      {approval && <Typography.Text strong>{title}</Typography.Text>}
      {approval && <Description text={field.description} />}
      <Form.Item name={name} label={approval ? undefined : title} extra={approval ? undefined : field.description}
        getValueProps={field.type === 'object' || field.type === 'array' ? value => ({ value: value === undefined ? '' : typeof value === 'string' ? value : JSON.stringify(value, null, 2) }) : undefined}
        rules={[{ required: schema.required?.includes(key), message: `请${approval ? '选择批准或拒绝' : `填写${title}`}` },
          { validator: async (_, value) => validateField(field, value) }]}>{control}</Form.Item>
    </div>;
  });
}

function InteractionForm({ initial }: { initial: HumanInteraction }) {
  const { token } = theme.useToken();
  const [form] = Form.useForm();
  const [interaction, setInteraction] = useState(initial);
  const [checking, setChecking] = useState(true);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState<HumanSubmission['runResult']>();
  const [revision, setRevision] = useState(0);
  const [now, setNow] = useState(() => Date.now());
  const submitting = useRef(false);
  const accessToken = initial.accessToken;
  useEffect(() => {
    const controller = new AbortController();
    if (!accessToken) return;
    requestHumanInteraction<HumanInteraction>(accessToken, undefined, controller.signal).then(current => {
      if (controller.signal.aborted) return;
      setInteraction({ ...initial, ...current, accessToken });
      form.setFieldsValue(current.status === 'submitted' ? current.submittedValues : schemaDefaults(current.schema));
      setError('');
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure instanceof Error ? failure.message : '无法读取表单状态，请重试。');
    }).finally(() => { if (!controller.signal.aborted) setChecking(false); });
    return () => controller.abort();
  }, [accessToken, initial, form, revision]);
  useEffect(() => {
    if (!interaction.expiresAt && !initial.expirationTime) return;
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [interaction.expiresAt, initial.expirationTime]);
  const status = interaction.status?.toLowerCase();
  const submitted = status === 'submitted';
  const expired = status === 'expired' || (interaction.expiresAt ? Date.parse(interaction.expiresAt) <= now : initial.expirationTime ? initial.expirationTime * 1000 <= now : false);
  const unavailable = status && !['pending', 'submitted'].includes(status);
  const blocked = checking || loading || submitted || expired || !!unavailable || !!error;
  const after = useMemo(() => continuation(result), [result]);
  const submitText = interaction.submitButtonText || String(interaction.schema['x-submit-button-text'] || '提交并继续');
  const submit = async (raw: Record<string, unknown>) => {
    if (submitting.current || blocked || !accessToken) return;
    submitting.current = true;
    setLoading(true);
    setError('');
    try {
      const values = submissionValues(interaction.schema, raw);
      validateField(interaction.schema, values);
      const response = await requestHumanInteraction<HumanSubmission>(accessToken, values);
      if (!response.accepted && !response.duplicate) throw new Error('本次提交未被接受，请重新加载表单后重试。');
      setInteraction(current => ({ ...current, ...response.interaction, status: 'submitted', submittedValues: values }));
      setResult(response.runResult);
    } catch (failure) { setError(failure instanceof Error ? failure.message : '提交失败，请重试。'); }
    finally { submitting.current = false; setLoading(false); }
  };
  return <section aria-label={interaction.title || '人工处理'} style={{ marginBlock: 12, padding: 16, border: `1px solid ${token.colorBorder}`, borderRadius: token.borderRadiusLG, background: token.colorBgContainer, color: token.colorText, minWidth: 0, maxWidth: '100%' }}>
    <Space wrap style={{ marginBottom: 12 }}><Typography.Text strong>{interaction.title || interaction.schema.title || '人工处理'}</Typography.Text>
      <Tag color={submitted ? 'success' : expired ? 'default' : 'warning'}>{submitted ? '已提交' : expired ? '已过期' : '待处理'}</Tag></Space>
    <Description text={interaction.prompt || interaction.schema.description} />
    {checking && <Skeleton active paragraph={{ rows: 2 }} />}<Form style={{ display: checking ? 'none' : undefined }} form={form} layout="vertical" disabled={!!blocked} initialValues={schemaDefaults(interaction.schema)} onFinish={submit}>
      <Fields schema={interaction.schema} />
      {!submitted && !expired && !unavailable && <Button aria-label={submitText} type="primary" htmlType="submit" loading={loading} disabled={!!blocked}>{submitText}</Button>}
    </Form>
    {error && <Alert style={{ marginTop: 12 }} type="error" showIcon title={error} action={accessToken && <Button size="small" onClick={() => { setChecking(true); setRevision(value => value + 1); }}>重试</Button>} />}
    {expired && !submitted && <Alert type="warning" showIcon title="表单已过期，请重新发起请求。" />}
    {unavailable && !expired && <Alert type="info" title="该表单当前无法提交，请稍后重试或重新发起请求。" />}
    {submitted && <Typography.Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 0 }}>已提交处理结果{!result ? '。' : '，流程已继续。'}</Typography.Paragraph>}
    {result?.error && <Alert style={{ marginTop: 12 }} type="error" title={result.error} />}
    {after.text && <XMarkdown components={HUMAN_INPUT_MARKDOWN_COMPONENTS}>{after.text}</XMarkdown>}
    {after.next && <InteractionForm key={after.next.accessToken} initial={after.next} />}
  </section>;
}

/** Shared by the full Agent window, embedded assistants, and reusable chat widgets. */
export default function HumanInput({ value, streamStatus }: { value?: string; streamStatus?: 'loading' | 'done' }) {
  const initial = useMemo(() => parseHumanInput(value), [value]);
  if (streamStatus === 'loading') return <Skeleton active paragraph={{ rows: 2 }} />;
  if (!initial) return <Alert type="warning" showIcon title="表单数据不完整，请刷新对话后重试。" />;
  if (!initial.accessToken) return <Alert type="warning" showIcon title="表单缺少提交凭据，请刷新对话后重试。" />;
  return <InteractionForm key={initial.accessToken || initial.interactionId} initial={initial} />;
}
const HUMAN_INPUT_MARKDOWN_COMPONENTS = {
  ...ARTIFACT_MEDIA_COMPONENTS, 'human-input': HumanInput,
} as unknown as React.ComponentProps<typeof XMarkdown>['components'];
