import type { HttpCore } from './core';

export type SkillStatus = 'DRAFT' | 'PUBLISHED' | 'DISABLED';
export interface SkillEntity {
  id: string;
  tenantId?: string;
  code: string;
  name: string;
  description?: string;
  instructions: string;
  status: SkillStatus;
  toolNamesJson?: string;
  version?: number;
  packageHash?: string;
  createdAt?: string;
  updatedAt?: string;
}
export interface SaveSkillRequest {
  code: string;
  name: string;
  description?: string;
  instructions: string;
  status?: SkillStatus;
  toolNames?: string[];
}
export interface SkillReview {
  version: number;
  sandboxAvailable: boolean;
  script?: string | null;
}
export interface SkillOutput {
  stdout: string;
  stderr: string;
  success: boolean;
}

export interface SkillsNamespace {
  upload(file: File, target?: SkillEntity): Promise<SkillEntity>;
  review(id: string): Promise<SkillReview>;
  execute(id: string, version: number, stdin: string): Promise<SkillOutput>;
  list(status?: SkillStatus): Promise<SkillEntity[]>;
  get(id: string): Promise<SkillEntity>;
  create(request: SaveSkillRequest): Promise<SkillEntity>;
  update(id: string, request: SaveSkillRequest): Promise<SkillEntity>;
  setStatus(id: string, status: SkillStatus, version?: number): Promise<SkillEntity>;
  remove(id: string): Promise<void>;
}
export function createSkillsNamespace(core: HttpCore): SkillsNamespace {
  return {
    upload: (file, target) => {
      const data = new FormData();
      data.append('file', file);
      const query = target
        ? '?' + new URLSearchParams({ id: target.id, version: String(target.version) })
        : '';
      return core.upload('/skills/upload' + query, data);
    },
    review: (id) => core.request(`/skills/${id}/package`, { cache: 'no-store' }),
    execute: (id, version, stdin) =>
      core.request(
        `/skills/${id}/execute`,
        { method: 'POST', body: JSON.stringify({ version, stdin }) },
        { timeoutMs: 70000 },
      ),
    list: (status) => core.request(`/skills${status ? `?status=${status}` : ''}`),
    get: (id) => core.request(`/skills/${id}`),
    create: (body) => core.request('/skills', { method: 'POST', body: JSON.stringify(body) }),
    update: (id, body) =>
      core.request(`/skills/${id}`, { method: 'PUT', body: JSON.stringify(body) }),
    setStatus: (id, status, version) =>
      core.request(`/skills/${id}/status`, {
        method: 'POST',
        body: JSON.stringify({ status, version }),
      }),
    remove: (id) => core.request(`/skills/${id}`, { method: 'DELETE' }),
  };
}
