<script setup lang="ts">
import { computed } from 'vue';
import {
  BookOpen, Bot, BrainCircuit, CalendarClock, Clapperboard, FilePenLine,
  GraduationCap, Image, Mail, MessagesSquare, Network, Users, Video, Workflow,
} from '@lucide/vue';
import type { AppMode } from '../adapters/types';
import type { AppType } from '../types';

const props = defineProps<{
  mode?: AppMode | AppType;
  name?: string;
  icon?: string;
  background?: string;
}>();

// Only replace the original default avatar. Explicit choices travel with the app.
const custom = computed(() => props.icon && (props.icon !== '🤖'
  || (props.background && props.background.toLowerCase() !== '#ffead5')));
const glyph = computed(() => {
  const name = props.name ?? '';
  if (/数字人/.test(name)) return [Clapperboard, '#8764ff'] as const;
  if (/视频/.test(name)) return [Video, '#417bfa'] as const;
  if (/图像|图片|绘画/.test(name)) return [Image, '#df5395'] as const;
  if (/知识/.test(name)) return [BookOpen, '#099e91'] as const;
  if (/邮件/.test(name)) return [Mail, '#e0872a'] as const;
  if (/定时/.test(name)) return [CalendarClock, '#ea8251'] as const;
  if (/校园|招生/.test(name)) return [GraduationCap, '#457ef5'] as const;
  if (/人工|企业微信/.test(name)) return [Users, '#10a382'] as const;
  if (/MCP/i.test(name)) return [Network, '#9962e9'] as const;
  switch (props.mode) {
    case 'chat':
    case 'chatbot': return [MessagesSquare, '#148dca'] as const;
    case 'chatflow': return [BrainCircuit, '#0ca4c9'] as const;
    case 'workflow': return [Workflow, '#7766ef'] as const;
    case 'completion':
    case 'text-generator': return [FilePenLine, '#e68535'] as const;
    default: return [Bot, '#417bfa'] as const;
  }
});
</script>

<template>
  <span v-if="custom" class="app-glyph custom" :style="{ backgroundColor: background }" aria-hidden="true">{{ icon }}</span>
  <span v-else class="app-glyph" :style="{ '--glyph': glyph[1] }" aria-hidden="true">
    <component :is="glyph[0]" :size="23" :stroke-width="1.85" />
  </span>
</template>

<style scoped>
.app-glyph {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  border-radius: inherit;
  color: white;
  background: linear-gradient(145deg, color-mix(in srgb, var(--glyph) 76%, white), var(--glyph) 60%, color-mix(in srgb, var(--glyph) 84%, #192366));
  box-shadow: inset 0 1px 1px rgb(255 255 255 / 35%), inset 0 -1px 2px rgb(0 0 0 / 10%);
}
.app-glyph.custom { font-size: 21px; background: var(--secondary); }
.app-glyph > svg { width: 56%; height: 56%; }
</style>
