<script setup lang="ts">
import { Button as AsShadcnButton } from '../../ui/shadcn/button';
import { Input as AsShadcnInput } from '../../ui/shadcn/input';
import { Textarea as AsShadcnTextarea } from '../../ui/shadcn/textarea';

/**
 * CreateAppModal — Dify-parity two-pane "create application" dialog.
 *
 * Layout:
 *
 *   ┌──────────────────────────────────────────────────────────────┐
 *   │ 创建应用           从空白开始一个 AI 应用           ×        │
 *   ├────────────────────────────────┬─────────────────────────────┤
 *   │ 选择应用类型                    │  ┌─────────────────────┐    │
 *   │ ┌─────────┐ ┌─────────┐        │  │                     │    │
 *   │ │ chatflow│ │workflow │        │  │   应用类型缩略图      │    │
 *   │ └─────────┘ └─────────┘        │  │   (右侧随选中变化)   │    │
 *   │ 应用类型                    │  │                     │    │
 *   │ ┌────┐┌────┐┌────┐             │  └─────────────────────┘    │
 *   │ │chat││agent││textg│           │                             │
 *   │ └────┘└────┘└────┘             │  标题                        │
 *   │ ── 分割线 ──                    │  用户视角的一句话说明         │
 *   │ 应用名称                        │                             │
 *   │ [                        ][🤖]  │                             │
 *   │ 描述                            │                             │
 *   │ [                            ]  │                             │
 *   │                                 │                             │
 *   │      取消    创建 ⌘↵            │                             │
 *   └────────────────────────────────┴─────────────────────────────┘
 *
 * Emits `create({appType, name, description, icon})` — parent decides where
 * to route: workflow → visual designer; others → open the model-picking form
 * with those fields preseeded.
 */
import { computed, ref, watch } from 'vue';

import AppGlyph from './AppGlyph.vue';
import { Button, Modal } from '../../ui';
import { APP_TYPES } from '../composables/useAgentStudio';
import type { AppType, AppTypeDescriptor } from '../types';

interface AppIcon {
  emoji: string;
  background: string;
}

interface Props {
  open: boolean;
  /** Whitelist a subset of app types to show. */
  allow?: AppType[];
}

const props = withDefaults(defineProps<Props>(), {
  allow: () => ['chatbot', 'agent', 'workflow', 'chatflow', 'text-generator'],
});

const emit = defineEmits<{
  (e: 'update:open', v: boolean): void;
  (
    e: 'create',
    payload: {
      appType: AppType;
      name: string;
      description: string;
      icon: AppIcon;
    },
  ): void;
}>();

// -------- state --------
const APP_TYPE_ORDER: AppType[] = [
  'chatflow',
  'workflow',
  'agent',
  'chatbot',
  'text-generator',
];
const appCards = computed<AppTypeDescriptor[]>(() =>
  APP_TYPES.filter((a) => props.allow.includes(a.id)).sort(
    (a, b) => APP_TYPE_ORDER.indexOf(a.id) - APP_TYPE_ORDER.indexOf(b.id),
  ),
);

const selectedType = ref<AppType>('chatbot');

const currentDesc = computed<AppTypeDescriptor | undefined>(() =>
  APP_TYPES.find((a) => a.id === selectedType.value),
);

const name = ref('');
const description = ref('');
const icon = ref<AppIcon>({ emoji: '🤖', background: '#FFEAD5' });

// Small emoji + swatch palette; matches Dify's "app icon picker" light version.
const EMOJIS = ['🤖', '💬', '🧠', '📝', '🎯', '⚡', '🔧', '📊', '💡', '🚀', '📚', '🌐'];
const SWATCHES = [
  '#FFEAD5',
  '#EEF4FF',
  '#DCFCE7',
  '#FCE7F3',
  '#FEF3C7',
  '#EDE9FE',
  '#DBEAFE',
  '#FFE4E6',
];
const showIconPicker = ref(false);

// -------- lifecycle --------
watch(
  () => props.open,
  (v) => {
    if (v) {
      // Reset form each time the modal opens so a cancelled draft doesn't come back.
      name.value = '';
      description.value = '';
      icon.value = { emoji: '🤖', background: '#FFEAD5' };
      // Pre-select chatbot when allowed, otherwise the first allowed type.
      if (props.allow.includes('chatbot')) selectedType.value = 'chatbot';
      else if (props.allow[0]) selectedType.value = props.allow[0];
      showIconPicker.value = false;
    }
  },
);

function close() {
  emit('update:open', false);
}

function submit() {
  if (!name.value.trim()) return;
  emit('create', {
    appType: selectedType.value,
    name: name.value.trim(),
    description: description.value.trim(),
    icon: { ...icon.value },
  });
  close();
}

function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
    e.preventDefault();
    submit();
  } else if (e.key === 'Escape') {
    close();
  }
}
</script>

<template>
  <Modal
    :open="open"
    class="as-modal-panel"
    :body-style="{ padding: 0 }"
    centered
    width="min(1080px, 96vw)"
    @cancel="close"
    @keydown="onKeydown"
  >
    <template #title>
      <div class="as-modal-heading">
        <div class="as-modal-title">创建应用</div>
        <div class="as-modal-subtitle">从空白开始配置一个 AI 应用</div>
      </div>
    </template>

        <!-- Two-pane body -->
        <div class="as-body">
          <!-- LEFT: type tiles + form -->
          <div class="as-left">
            <div class="as-section-label">选择应用类型</div>

            <!-- Application type tiles -->
            <div v-if="appCards.length > 0" class="as-tile-row">
              <AsShadcnButton variant="ghost"
                v-for="a in appCards"
                :key="a.id"
                class="as-tile"
                :class="{ 'as-tile-active': selectedType === a.id }"
                :aria-pressed="selectedType === a.id"
                @click="selectedType = a.id"
              >
                <div class="as-tile-icon"><AppGlyph :mode="a.id" /></div>
                <div class="as-tile-title">{{ a.title }}</div>
                <div class="as-tile-desc">{{ a.description }}</div>
              </AsShadcnButton>
            </div>

            <div class="as-divider" />

            <!-- Form: name + icon (side by side) -->
            <div class="as-field">
              <label class="as-label">
                应用名称 <span class="as-req">*</span>
              </label>
              <div class="as-name-row">
                <AsShadcnInput
                  v-model="name"
                  aria-label="应用名称"
                  class="as-input"
                  placeholder="给你的应用起个名字"
                  maxlength="60"
                />
                <AsShadcnButton variant="ghost"
                  type="button"
                  class="as-icon-btn"
                  aria-label="选择应用图标"
                  title="点击选择应用图标"
                  @click="showIconPicker = !showIconPicker"
                >
                  <AppGlyph :mode="selectedType" :name="name" :icon="icon.emoji" :background="icon.background" />
                </AsShadcnButton>
              </div>
              <!-- Icon picker: emoji grid + swatch strip -->
              <div v-if="showIconPicker" class="as-icon-picker">
                <div class="as-emoji-grid">
                  <AsShadcnButton variant="ghost"
                    v-for="e in EMOJIS"
                    :key="e"
                    type="button"
                    class="as-emoji-btn"
                    :class="{ 'as-emoji-active': icon.emoji === e }"
                    @click="icon.emoji = e"
                  >
                    {{ e }}
                  </AsShadcnButton>
                </div>
                <div class="as-swatch-row">
                  <AsShadcnButton variant="ghost"
                    v-for="s in SWATCHES"
                    :key="s"
                    type="button"
                    class="as-swatch"
                    :class="{ 'as-swatch-active': icon.background === s }"
                    :style="{ background: s }"
                    @click="icon.background = s"
                  />
                </div>
              </div>
            </div>

            <div class="as-field">
              <label class="as-label">
                描述 <span class="as-optional">（可选）</span>
              </label>
              <AsShadcnTextarea
                v-model="description"
                aria-label="描述"
                class="as-textarea"
                placeholder="用一两句话说清这个应用要做什么"
                maxlength="255"
                rows="2"
              />
            </div>

          </div>

          <!-- RIGHT: preview pane -->
          <div class="as-right">
            <div class="as-preview-title">
              <div class="as-preview-eyebrow">应用预览</div>
              <div class="as-preview-heading">{{ currentDesc?.title }}</div>
              <div class="as-preview-desc">{{ currentDesc?.description }}</div>
            </div>
            <div class="as-preview-canvas" v-html="currentDesc?.previewSvg ?? ''" />
            <div class="as-preview-hint">{{ currentDesc?.hint }}</div>
          </div>
        </div>
        <template #footer>
          <Button @click="close">取消</Button>
          <Button
            type="primary"
            :disabled="!name.trim()"
            @click="submit"
          >
            创建应用
          </Button>
        </template>
  </Modal>
</template>

<style scoped>
.as-body {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
}
.as-left, .as-right {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 14px;
  padding: 22px 24px;
}
.as-right {
  border-left: 1px solid var(--border);
  background: var(--muted);
}
.as-section-label { font-size: 14px; font-weight: 600; }
.as-tile-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.as-tile {
  display: grid;
  grid-template-columns: 36px minmax(0, 1fr);
  grid-template-rows: auto 1fr;
  gap: 4px 10px;
  align-items: start;
  padding: 12px;
  white-space: normal;
  height: auto;
  text-align: left;
  background: var(--card);
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.as-tile:last-child:nth-child(odd) { grid-column: 1 / -1; }
.as-tile-icon { grid-row: 1 / 3; width: 36px; height: 36px; border-radius: 9px; }
.as-tile-title { font-size: 14px; font-weight: 600; color: var(--foreground); }
.as-tile-desc { font-size: 12px; line-height: 1.6; color: var(--muted-foreground); }
.as-tile:hover { background: var(--accent); border-color: var(--input); }
.as-tile-active {
  background: color-mix(in srgb, var(--as-highlight) 8%, var(--card));
  border-color: var(--as-highlight);
  box-shadow: inset 0 0 0 1px var(--as-highlight);
}
.as-divider { height: 1px; background: var(--border); margin-block: 2px; }
@media (max-width: 940px) {
  .as-body { grid-template-columns: minmax(0, 1fr); }
  .as-right { display: none; }
}
@media (max-width: 620px) {
  .as-left { padding: 16px; gap: 12px; }
  .as-tile-row { grid-template-columns: minmax(0, 1fr); gap: 6px; }
  .as-tile { padding: 9px 10px; }
}

/* Form fields */
.as-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.as-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--foreground);
}
.as-req {
  color: #dc2626;
}
.as-optional {
  margin-left: 4px;
  font-weight: 400;
  font-size: 12px;
  color: var(--muted-foreground);
}
.as-name-row {
  display: flex;
  gap: 10px;
  align-items: center;
}
.as-input {
  flex: 1;
  padding: 8px 12px;
  font-size: 13px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--background);
  color: var(--foreground);
  transition: border-color 0.15s ease;
}
.as-input:focus {
  outline: none;
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 15%, transparent);
}
.as-textarea {
  padding: 8px 12px;
  font-size: 13px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--background);
  color: var(--foreground);
  font-family: inherit;
  resize: vertical;
  min-height: 60px;
  transition: border-color 0.15s ease;
}
.as-textarea:focus {
  outline: none;
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 15%, transparent);
}
.as-icon-btn {
  width: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: 1px solid var(--border);
  border-radius: 10px;
  font-size: 22px;
  cursor: pointer;
  transition: transform 0.15s ease;
}
.as-icon-btn:hover {
  transform: scale(1.05);
}

/* Icon picker inline panel */
.as-icon-picker {
  margin-top: 8px;
  padding: 10px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--muted);
}
.as-emoji-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 4px;
}
.as-emoji-btn {
  padding: 4px;
  font-size: 18px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  cursor: pointer;
  transition: background 0.15s ease;
}
.as-emoji-btn:hover {
  background: var(--background);
}
.as-emoji-active {
  background: var(--background);
  border-color: var(--primary);
}
.as-swatch-row {
  margin-top: 8px;
  display: flex;
  gap: 6px;
}
.as-swatch {
  width: 24px;
  height: 24px;
  padding: 0;
  border-radius: 50%;
  border: 1.5px solid #fff;
  outline: 1px solid var(--border);
  cursor: pointer;
  transition: transform 0.15s ease;
}
.as-swatch:hover {
  transform: scale(1.15);
}
.as-swatch-active {
  outline: 2px solid var(--primary);
}

/* Right pane preview */
.as-preview-eyebrow {
  font-size: 12px;
  font-weight: 600;
  color: var(--muted-foreground);
  letter-spacing: 0.08em;
  text-transform: uppercase;
}
.as-preview-heading {
  margin-top: 2px;
  font-size: 15px;
  font-weight: 600;
  color: var(--foreground);
}
.as-preview-desc {
  margin-top: 4px;
  font-size: 12px;
  color: var(--muted-foreground);
  line-height: 1.5;
}
.as-preview-canvas {
  margin-top: 4px;
  padding: 8px;
  background: repeating-linear-gradient(
      135deg,
      transparent,
      transparent 4px,
      rgba(15, 23, 42, 0.04) 4px,
      rgba(15, 23, 42, 0.04) 5px
    ),
    var(--background);
  border: 1px solid var(--border);
  border-radius: 12px;
  overflow: hidden;
  flex: 1;
  min-height: 220px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.as-preview-canvas :deep(svg) {
  width: 100%;
  height: auto;
  max-height: 340px;
  display: block;
  border-radius: 8px;
  box-shadow: 0 6px 16px rgba(15, 23, 42, 0.1);
}
.as-preview-hint {
  padding: 8px 12px;
  font-size: 12px;
  color: var(--muted-foreground);
  background: var(--card);
  border: 1px dashed var(--border);
  border-radius: 8px;
}

@media (prefers-reduced-motion: reduce) {
  .as-icon-btn, .as-emoji-btn { transition: none; }
}
</style>
