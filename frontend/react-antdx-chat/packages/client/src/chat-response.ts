const listeners = new Set<(endpoint: string, message: string) => void>();
export function onInvocationChanged(listener: (endpoint: string, message: string) => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

interface Failure {
  code?: string;
  message?: string;
  error?: string | { message?: string; code?: string };
  data?: Failure;
}

/** Both JSON rejections and SSE errors invalidate only the affected app. Never replay a paid request. */
export function invocationFailure(endpoint: string, body?: Failure) {
  const detail = body?.data ?? body;
  const error = detail?.error;
  const text = detail?.message ?? body?.message ?? (typeof error === 'string' ? error : error?.message);
  const code = [body?.code, detail?.code, typeof error === 'object' && error?.code, text].join(' ');
  if (/\b(config_changed|model_unavailable)\b/i.test(code)) {
    const message = /model_unavailable/i.test(code) ? '所选模型已不可用，请重新选择后发送。' : '应用参数已更新，请确认后重新发送。';
    for (const notify of listeners) notify(endpoint, message);
    return message;
  }
  if (/\binvalid_parameter\b/i.test(code)) return text || '参数无效，请检查后重新发送。';
}

/** Preserve backend error messages before the SDK replaces them with an HTTP status. */
export async function checkChatResponse(response: Response, endpoint = ''): Promise<Response> {
  if (response.ok) return response;

  let message = `聊天请求失败（HTTP ${response.status}）`;
  try {
    const body = await response.clone().json();
    const detail = invocationFailure(endpoint, body) || body?.message || body?.error?.message || body?.error;
    if (typeof detail === 'string' && detail.trim()) message = detail;
  } catch {
    // Empty bodies and proxy HTML errors still need a useful status message.
  }
  throw new Error(message);
}
