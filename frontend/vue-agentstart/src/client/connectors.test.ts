import { describe, expect, it, vi } from 'vitest';
import { createConnectorsNamespace } from './connectors';

describe('connectors namespace', () => {
  it('encodes connector identifiers and never sends caller-supplied tenant parameters', async () => {
    const request = vi.fn().mockResolvedValue({ success: true });
    const api = createConnectorsNamespace({ request } as any);
    await api.execute('open claw', 'qq/bot', 'send message', { text: 'hi' }, 'tenant one');
    expect(request).toHaveBeenCalledWith(
      '/connectors/open%20claw/qq%2Fbot/actions/send%20message/execute',
      { method: 'POST', body: JSON.stringify({ text: 'hi' }) },
    );
  });

  it('uploads raw audio, resolves file tickets and respects the declared timeout', async () => {
    const request = vi.fn().mockResolvedValueOnce({ artifactId: '1' })
      .mockResolvedValueOnce({ url: '/agent-start/artifacts/1/content?ticket=test' })
      .mockResolvedValueOnce({ success: true });
    const api = createConnectorsNamespace({ request, proxyBase: '/api' } as any);
    const file = new File(['fixture'], 'audio.wav');
    await api.uploadAudio(file);
    expect(request).toHaveBeenCalledWith('/audio-files', {
      method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body: file,
    });
    expect(await api.artifactUrl('1', true)).toBe('/api/agent-start/artifacts/1/content?ticket=test');
    await api.execute('plugin', 'media.audio', 'transcribe', { audio: '1' }, undefined, 190000);
    expect(request.mock.calls[2][2]).toEqual({ timeoutMs: 190000 });
  });

  it('uses explicit installation lifecycle endpoints', async () => {
    const request = vi.fn().mockResolvedValue(undefined);
    const api = createConnectorsNamespace({ request } as any);
    await api.setInstallationEnabled('install/1', false, 'acme');
    expect(request.mock.calls[0][0]).toBe('/connector-installations/install%2F1/disable');
  });
});
