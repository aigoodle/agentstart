<script setup lang="ts">
import { SettingOutlined } from '@ant-design/icons-vue'
import { ref } from 'vue'
import {
  getAgentStartColorForeground, UiButton, UiInput, UiLabel, UiSeparator, UiSheet, UiSheetContent,
  UiSheetDescription, UiSheetHeader, UiSheetTitle,
} from 'vue-agent-start/shell'
import { useTheme, type ThemeMode } from '../composables/useTheme'
import { useThemeColor } from '../composables/useThemeColor'
import { useVisualMode } from '../composables/useVisualMode'

defineOptions({ inheritAttrs: false })
const open = ref(false)
const { mode: themeMode, set: setTheme } = useTheme()
const { isTech, set: setVisual } = useVisualMode()
const { color, presets, setColor } = useThemeColor()
const modes: { value: ThemeMode; label: string }[] = [
  { value: 'light', label: '明亮' }, { value: 'dark', label: '暗黑' }, { value: 'system', label: '跟随系统' },
]
</script>

<template>
  <UiButton v-bind="$attrs" variant="ghost" size="icon-sm" aria-label="偏好设置" title="偏好设置" @click="open = true"><SettingOutlined /></UiButton>
  <UiSheet v-model:open="open">
    <UiSheetContent show-close class="preferences-sheet">
      <UiSheetHeader>
        <UiSheetTitle>偏好设置</UiSheetTitle>
        <UiSheetDescription>选择主题模式、视觉风格和主题颜色。</UiSheetDescription>
      </UiSheetHeader>
      <section class="preferences-section">
        <UiLabel>主题模式</UiLabel>
        <div class="preferences-options as-management-segments">
          <UiButton v-for="item in modes" :key="item.value" variant="ghost"
            :aria-pressed="themeMode === item.value" @click="setTheme(item.value)">{{ item.label }}</UiButton>
        </div>
      </section>
      <UiSeparator />
      <section class="preferences-section">
        <UiLabel>视觉风格</UiLabel>
        <div class="preferences-options as-management-segments">
          <UiButton variant="ghost" :aria-pressed="isTech" @click="setVisual('tech')">科技模式</UiButton>
          <UiButton variant="ghost" :aria-pressed="!isTech" @click="setVisual('normal')">普通模式</UiButton>
        </div>
      </section>
      <UiSeparator />
      <section class="preferences-section">
        <UiLabel for="theme-color">主题颜色</UiLabel>
        <div class="preferences-colors">
          <UiButton v-for="c in presets" :key="c" variant="outline" size="icon-sm" :aria-label="`主题颜色 ${c}`"
            :aria-pressed="color.toLowerCase() === c.toLowerCase()" :style="{ backgroundColor: c, color: getAgentStartColorForeground(c) }"
            @click="setColor(c)">{{ color.toLowerCase() === c.toLowerCase() ? '✓' : '' }}</UiButton>
        </div>
        <div class="preferences-color-custom">
          <UiInput id="theme-color" type="color" :model-value="color" aria-label="自定义主题颜色" @update:model-value="setColor(String($event))" />
          <UiInput :model-value="color" aria-label="主题颜色十六进制值" maxlength="7" @update:model-value="setColor(String($event))" />
        </div>
      </section>
    </UiSheetContent>
  </UiSheet>
</template>

<style>
.preferences-sheet { width: min(380px, 100vw); overflow-y: auto; font-family: var(--as-font-family); }
.preferences-sheet :is(h2, p) { margin: 0; text-align: left; }
.preferences-sheet [data-slot='sheet-close'] { top: 20px; }
.preferences-section { display: grid; gap: 12px; padding: 24px 0; }
.preferences-options button { flex: 1; }
.preferences-colors button { border-radius: 50%; }
.preferences-colors button[aria-pressed='true'] { outline: 2px solid var(--as-highlight); outline-offset: 2px; }
.preferences-color-custom input[type='color'] { padding: 3px; cursor: pointer; }
.preferences-colors { display: grid; grid-template-columns: repeat(5, 32px); gap: 12px; }
.preferences-color-custom { display: grid; grid-template-columns: 48px 1fr; gap: 8px; }
</style>
