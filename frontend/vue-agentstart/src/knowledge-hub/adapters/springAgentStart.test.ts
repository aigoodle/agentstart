/**
 * Unit tests for createSpringAgentStartAdapter.
 *
 * We stub `fetch` and assert the adapter (a) sends the right URL, method,
 * headers and body, (b) unwraps the {code, message, data} envelope, and
 * (c) surfaces errors through onError + throws.
 */
import { describe, expect, it, vi } from 'vitest';

import { createSpringAgentStartAdapter } from './springAgentStart';

function envelope<T>(data: T, code = 'ok') {
  return new Response(JSON.stringify({ code, data }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  });
}

function errorEnvelope(status: number, message: string, code = 'bad_request') {
  return new Response(JSON.stringify({ code, message }), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('createSpringAgentStartAdapter', () => {
  it('sends listDatasets to /{baseUrl}/agent-start/datasets — /agent-start is auto-namespaced', async () => {
    const fetchSpy = vi.fn().mockResolvedValue(envelope([]));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/api',
      fetch: fetchSpy as any,
    });
    await api.listDatasets();
    expect(fetchSpy).toHaveBeenCalledTimes(1);
    const call = fetchSpy.mock.calls[0]!;
    expect(call[0]).toBe('/api/agent-start/datasets');
  });

  it('strips trailing slashes from baseUrl before appending namespace', async () => {
    const fetchSpy = vi.fn().mockResolvedValue(envelope([]));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/api///',
      fetch: fetchSpy as any,
    });
    await api.listDatasets();
    expect(fetchSpy.mock.calls[0]![0]).toBe('/api/agent-start/datasets');
  });

  it('defaults baseUrl to /api when the option is omitted', async () => {
    const fetchSpy = vi.fn().mockResolvedValue(envelope([]));
    const api = createSpringAgentStartAdapter({ fetch: fetchSpy as any });
    await api.listDatasets();
    expect(fetchSpy.mock.calls[0]![0]).toBe('/api/agent-start/datasets');
  });

  it('allows empty baseUrl for direct-to-backend calls (no proxy)', async () => {
    const fetchSpy = vi.fn().mockResolvedValue(envelope([]));
    const api = createSpringAgentStartAdapter({
      baseUrl: '',
      fetch: fetchSpy as any,
    });
    await api.listDatasets();
    expect(fetchSpy.mock.calls[0]![0]).toBe('/agent-start/datasets');
  });

  it('sends async headers from the provider on every request', async () => {
    const fetchSpy = vi.fn().mockResolvedValue(envelope([]));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
      headers: async () => ({ Authorization: 'Bearer XYZ', 'X-Tenant': 'acme' }),
    });
    await api.listDatasets();
    const init = fetchSpy.mock.calls[0]![1];
    expect(init.headers.Authorization).toBe('Bearer XYZ');
    expect(init.headers['X-Tenant']).toBe('acme');
    expect(init.headers['Content-Type']).toBe('application/json');
  });

  it('unwraps the envelope on success', async () => {
    const rows = [{ id: '1', name: 'Docs', documentCount: 3 }];
    const fetchSpy = vi.fn().mockResolvedValue(envelope(rows));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
    });
    const result = await api.listDatasets();
    expect(result).toHaveLength(1);
    expect(result[0]!.name).toBe('Docs');
  });

  it('serializes JSON body for POST', async () => {
    const created = { id: 'ds-1', name: 'x', documentCount: 0 };
    const fetchSpy = vi.fn().mockResolvedValue(envelope(created));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
    });
    await api.createDataset({ name: 'x' });
    const init = fetchSpy.mock.calls[0]![1];
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body)).toEqual({ name: 'x' });
  });

  it('surfaces backend {message} via onError + throws', async () => {
    const onError = vi.fn();
    const fetchSpy = vi
      .fn()
      .mockResolvedValue(errorEnvelope(400, 'Name is required'));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
      onError,
    });
    await expect(api.listDatasets()).rejects.toThrow('Name is required');
    expect(onError).toHaveBeenCalledWith('Name is required');
  });

  it('falls back to status text when the error has no JSON body', async () => {
    const onError = vi.fn();
    const fetchSpy = vi
      .fn()
      .mockResolvedValue(new Response('nope', { status: 502 }));
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
      onError,
    });
    await expect(api.listDatasets()).rejects.toThrow(/^502/);
    expect(onError).toHaveBeenCalledWith(expect.stringMatching(/^502/));
  });

  it('rejects when code !== ok in a 200 envelope', async () => {
    const fetchSpy = vi
      .fn()
      .mockResolvedValue(envelope(null, 'validation_failed'));
    // Simulate a business error: 200 status + envelope error code.
    const bodyRes = new Response(
      JSON.stringify({ code: 'validation_failed', message: 'nope' }),
      { status: 200, headers: { 'Content-Type': 'application/json' } },
    );
    fetchSpy.mockResolvedValue(bodyRes);
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
    });
    await expect(api.listDatasets()).rejects.toThrow('nope');
  });

  it('applies request timeout via AbortSignal', async () => {
    const fetchSpy = vi.fn((_url: string, init: RequestInit) => {
      return new Promise((_resolve, reject) => {
        const signal = init.signal!;
        signal.addEventListener('abort', () => reject(new Error('aborted')));
        // never resolve — we want the timeout to fire
      });
    });
    const api = createSpringAgentStartAdapter({
      baseUrl: '/x',
      fetch: fetchSpy as any,
      timeoutMs: 10,
    });
    await expect(api.listDatasets()).rejects.toThrow('aborted');
  });
});

describe('document processing contract', () => {
  it('uses the document count and rule snapshot, without fetching an arbitrary page or fabricating metrics', async () => {
    const fetch = vi.fn().mockResolvedValue(envelope({
      name: 'guide.pdf', segmentCount: 201,
      processRuleJson: JSON.stringify({ template: 'MARKDOWN', chunkTokens: 420 }),
    }));
    const metadata = await createSpringAgentStartAdapter({ fetch }).loadDocumentMetadata('d', 'f');
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(metadata).toMatchObject({ totalChunks: 201, chunkMode: 'Markdown 标题', chunkMaxSize: 420 });
    expect(metadata.avgEmbedMs).toBeUndefined();
    expect(metadata.totalTokens).toBeUndefined();
  });

  it('sends an optional batch rule as JSON and never requests paid OCR during preview', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(envelope({ totalChunks: 0, chunks: [] }))
      .mockResolvedValueOnce(envelope({ id: 'doc', status: 'FAILED', errorMessage: 'OCR 未连接' }))
      .mockResolvedValueOnce(envelope({ id: 'doc-2', status: 'PENDING' }));
    const api = createSpringAgentStartAdapter({ fetch });
    const file = new File(['abc'], 'guide.txt');
    const rule = { template: 'PARENT_CHILD' as const, chunkTokens: 128, parentSeparators: ['##'], separators: ['。'], ocrEnabled: true };
    await api.previewChunks!(file, rule);
    expect(await api.uploadDocument('d', file, rule)).toMatchObject({ status: 'FAILED', errorMessage: 'OCR 未连接' });
    expect(await api.uploadDocument('d', file)).toMatchObject({ status: 'PROCESSING' });
    const forms = fetch.mock.calls.map(call => call[1].body as FormData);
    expect((forms[0].get('rule') as Blob).type).toBe('application/json');
    expect(JSON.parse(await (forms[0].get('rule') as Blob).text())).toEqual({ ...rule, ocrEnabled: false });
    expect(JSON.parse(await (forms[1].get('rule') as Blob).text())).toEqual(rule);
    expect(forms[2].has('rule')).toBe(false);
  });
});

it('offers chat models for the prompt-based reranker', async () => {
  const fetch = vi.fn().mockResolvedValue(envelope([]));
  await createSpringAgentStartAdapter({ fetch }).listRerankModels!();
  expect(fetch.mock.calls[0][0]).toContain('type=LLM');
});

it('extends the timeout only for explicit OCR uploads and reparse', async () => {
  vi.useFakeTimers();
  try {
    const fetch = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_, reject) => {
      init.signal!.addEventListener('abort', () => reject(new Error('aborted')));
    }));
    const api = createSpringAgentStartAdapter({ fetch: fetch as typeof window.fetch });
    const file = new File(['doc'], 'scan.pdf');
    const ordinary = api.uploadDocument('ds', file, { ocrEnabled: false }).catch(e => e);
    const ocr = api.uploadDocument('ds', file, { ocrEnabled: true }).catch(e => e);
    const reparse = api.reparseDocument!('ds', 'doc').catch(e => e);
    await vi.advanceTimersByTimeAsync(300_001);
    expect(await ordinary).toMatchObject({ code: 'ABORTED' });
    await vi.advanceTimersByTimeAsync(899_998);
    expect(fetch.mock.calls.map(([, init]) => init.signal!.aborted)).toEqual([true, false, false]);
    await vi.advanceTimersByTimeAsync(1);
    expect(await ocr).toMatchObject({ code: 'ABORTED' });
    expect(await reparse).toMatchObject({ code: 'ABORTED' });
  } finally {
    vi.useRealTimers();
  }
});
