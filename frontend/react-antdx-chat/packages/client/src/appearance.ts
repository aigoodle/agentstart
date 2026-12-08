import { useSyncExternalStore } from 'react';

export type Appearance = {
  mode: 'auto' | 'light' | 'dark';
  visual: 'tech' | 'simple';
  accent: 'cyan' | 'violet' | 'blue';
  motion: boolean;
  side: 'left' | 'right';
};
const defaults: Appearance = { mode: 'auto', visual: 'tech', accent: 'cyan', motion: true, side: 'right' };
const key = 'agentstart.chat.appearance.v1';
function read(): Appearance {
  try {
    const v = JSON.parse(localStorage.getItem(key) || '{}');
    return {
      mode: ['auto', 'light', 'dark'].includes(v.mode) ? v.mode : defaults.mode,
      visual: v.visual === 'simple' ? 'simple' : 'tech',
      accent: ['cyan', 'violet', 'blue'].includes(v.accent) ? v.accent : defaults.accent,
      motion: typeof v.motion === 'boolean' ? v.motion : true,
      side: v.side === 'left' ? 'left' : 'right',
    };
  } catch { return defaults; }
}
let current = read();
const listeners = new Set<() => void>();
function emit() { listeners.forEach((fn) => fn()); }
window.addEventListener('storage', (event) => { if (event.key === key || event.key === null) { current = read(); emit(); } });
export function setAppearance(patch: Partial<Appearance>) {
  current = { ...current, ...patch };
  try { localStorage.setItem(key, JSON.stringify(current)); } catch { /* Still usable without storage. */ }
  emit();
}
export function useAppearance() {
  return useSyncExternalStore((fn) => { listeners.add(fn); return () => { listeners.delete(fn); }; }, () => current);
}
export const accentColors = { cyan: '#12cdd4', violet: '#a78bfa', blue: '#568fff' };
