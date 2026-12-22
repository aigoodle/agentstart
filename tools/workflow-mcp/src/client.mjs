/** HTTP adapter to the existing authenticated AgentStart management API. */
export class AgentStartError extends Error {
  constructor(code, message, traceId) {
    super(message);
    this.code = code;
    this.traceId = traceId;
  }
  toJSON() {
    return { code: this.code, message: this.message, ...(this.traceId ? { traceId: this.traceId } : {}) };
  }
}

export class AgentStartClient {
  constructor({ baseUrl = 'http://127.0.0.1:18090/agent-start', token, timeoutMs = 60000, fetchImpl = fetch } = {}) {
    const url = new URL(baseUrl);
    if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) {
      throw new Error('baseUrl must be an HTTP(S) URL without credentials, query or fragment');
    }
    if (!Number.isInteger(timeoutMs) || timeoutMs <= 0) throw new Error('timeoutMs must be a positive integer');
    this.baseUrl = url.href.replace(/\/+$/, '');
    this.token = token;
    this.timeoutMs = timeoutMs;
    this.fetch = fetchImpl;
  }

  safeMessage(message) {
    let text = String(message).slice(0, 4000);
    if (this.token) text = text.split(this.token).join('[REDACTED]');
    return text;
  }

  async request(path, { method = 'GET', body } = {}) {
    let response;
    try {
      response = await this.fetch(`${this.baseUrl}${path}`, {
        method,
        headers: { Accept: 'application/json', ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
          ...(this.token ? { Authorization: `Bearer ${this.token}` } : {}) },
        ...(body === undefined ? {} : { body: JSON.stringify(body) }),
        signal: AbortSignal.timeout(this.timeoutMs),
        redirect: 'error',
      });
    } catch (error) {
      throw new AgentStartError(error.name === 'TimeoutError' ? 'TIMEOUT' : 'NETWORK',
        method === 'GET' ? 'Request failed. Check backend connectivity and timeout.'
          : 'Request failed. Check backend connectivity and timeout. Execution may still be running; inspect runs before retrying.');
    }
    let envelope;
    try { envelope = await response.json(); }
    catch { throw new AgentStartError(`HTTP_${response.status}`, 'Expected an AgentStart JSON response; check API base URL.'); }
    if (!response.ok || envelope?.code !== 'ok') {
      throw new AgentStartError(envelope?.code || `HTTP_${response.status}`,
        this.safeMessage(envelope?.message || 'AgentStart request rejected.'), envelope?.traceId);
    }
    return envelope.data ?? null;
  }
}

export function clientFromEnv(env = process.env) {
  return new AgentStartClient({ baseUrl: env.AGENTSTART_BASE_URL, token: env.AGENTSTART_TOKEN,
    timeoutMs: Number(env.AGENTSTART_TIMEOUT_MS || 60000) });
}
