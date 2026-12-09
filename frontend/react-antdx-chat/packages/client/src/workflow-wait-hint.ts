export interface WorkflowWaitReason {
  type?: string;
  form_token?: string;
  interaction_id?: string;
  access_token?: string;
  run_id?: string;
  prompt?: string;
  submit_button_text?: string;
  expiration_time?: number;
  node_title?: string;
  input_schema?: Record<string, unknown>;
}

/** Human input and explicit tool approvals share a form transport, but require different wording. */
export function workflowWaitHint(reason?: WorkflowWaitReason): string {
  if (reason?.type === 'APPROVAL' || reason?.input_schema?.['x-agent-run-id'] || reason?.node_title?.includes('工具审批')) {
    return '> 工作流已暂停，等待工具审批。请在审批表单中确认后继续。';
  }
  const title = reason?.node_title;
  return title
    ? `> 工作流已暂停，等待「${title}」填写并提交后继续。`
    : '> 工作流已暂停，请完成待处理的表单后继续。';
}

/** Keep live SSE forms and history forms on the same custom component contract. */
export function humanInputMarkup(reason?: WorkflowWaitReason, conversationId?: string): string {
  if (!reason?.input_schema || !reason.access_token) return '';
  const payload = { token: reason.form_token, interactionId: reason.interaction_id,
    accessToken: reason.access_token, runId: reason.run_id, conversationId,
    title: reason.node_title, prompt: reason.prompt, schema: reason.input_schema,
    submitButtonText: reason.submit_button_text, expirationTime: reason.expiration_time };
  const json = JSON.stringify(payload).replaceAll('&', '&amp;').replaceAll("'", '&#39;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');
  return `<human-input value='${json}'></human-input>`;
}
