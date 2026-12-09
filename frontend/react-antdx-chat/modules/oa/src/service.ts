import { validateLiveSnapshot } from './validation';
import type { OaService } from './types';
export type { OaService, OaSnapshot, OaItem, OaEvent, OaShortcut } from './types';
export { demoOaService } from './demo';
/** Opt-in adapter. This endpoint is a contract for a host BFF, not an existing backend route. */
export function createHttpOaService(endpoint: string): OaService {
  if (!endpoint.startsWith('/') || endpoint.startsWith('//') || endpoint.includes('\\') || [...endpoint].some(char => char.charCodeAt(0) <= 32)) throw new Error('OA 聚合接口必须使用同源绝对路径');
  return { async load(signal) {
    const response = await fetch(endpoint, { signal, credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' } });
    if (!response.ok) throw new Error(response.status === 401 ? '登录已过期，请重新登录后重试。' : '暂时无法连接 OA，请稍后重试。');
    const snapshot: unknown = await response.json();
    validateLiveSnapshot(snapshot);
    return snapshot;
  } };
}
