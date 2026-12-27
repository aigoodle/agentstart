<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { CheckOutlined, ReloadOutlined, SettingOutlined } from '@ant-design/icons-vue'
import { getAgentStartColorForeground, UiDialogDescription, UiDialogTitle, UiSwitch } from 'vue-agent-start/shell'
import { useThemeColor } from '../composables/useThemeColor'
import { useMotion } from '../composables/useMotion'
import { temporaryPreferences } from '../composables/appearanceStorage'
import ThemeToggle from './ThemeToggle.vue'
import VisualModeToggle from './VisualModeToggle.vue'

const motion = useMotion()
const { color, presets, setColor, reset, defaultColor } = useThemeColor()
const draft = ref(color.value)
const valid = computed(() => /^#[\da-f]{6}$/i.test(draft.value))
watch(color, value => { draft.value = value })

function selectColor(value: string) {
  draft.value = value
  if (valid.value) setColor(value)
}
function restoreColor() {
  draft.value = defaultColor
  reset()
}
</script>

<template>
  <header class="settings-title">
    <span><SettingOutlined aria-hidden="true" /></span>
    <div>
      <UiDialogTitle>工作台设置</UiDialogTitle>
      <UiDialogDescription aria-live="polite">
        {{ temporaryPreferences ? '浏览器无法保存偏好，刷新后可能丢失更改。' : '即时生效，自动保存到本机。' }}
      </UiDialogDescription>
    </div>
  </header>
  <div class="settings-body">
    <section>
      <h3>颜色模式</h3>
      <ThemeToggle />
    </section>
    <section>
      <h3>视觉风格</h3>
      <VisualModeToggle />
    </section>
    <section>
      <div class="settings-row">
        <h3>主题色</h3>
        <button class="reset-color" type="button" @click="restoreColor"><ReloadOutlined aria-hidden="true" />恢复默认色</button>
      </div>
      <div class="swatches" role="group" aria-label="主题颜色">
        <button v-for="c in presets" :key="c" type="button" :aria-label="`主题颜色 ${c}`" :title="c.toUpperCase()"
          :aria-pressed="color.toLowerCase() === c" :style="{ '--swatch': c, color: getAgentStartColorForeground(c) }"
          @click="selectColor(c)">
          <CheckOutlined v-if="color.toLowerCase() === c" aria-hidden="true" />
        </button>
      </div>
      <div class="settings-row custom-color">
        <label for="theme-color">自定义颜色</label>
        <div class="color-field">
          <input id="theme-color" type="color" :value="color" aria-label="自定义主题颜色"
            @input="selectColor(($event.target as HTMLInputElement).value)" />
          <input type="text" aria-label="主题颜色十六进制值" spellcheck="false" autocomplete="off"
            maxlength="7" :value="draft" :aria-invalid="!valid" @keydown.enter="($event.target as HTMLInputElement).blur()"
            @input="selectColor(($event.target as HTMLInputElement).value)" @blur="draft = color" />
        </div>
      </div>
      <p v-if="!valid" role="status">请输入 # 和六位十六进制色值，例如 #1677ff。</p>
    </section>
    <section class="settings-row motion-setting">
      <div>
        <h3>界面动效</h3>
        <p>控制导航、菜单和弹窗的过渡动画</p>
      </div>
      <UiSwitch v-model="motion" aria-label="界面动效" />
    </section>
  </div>
</template>

<style scoped>
.settings-title, .settings-row { display: flex; gap: 12px; align-items: center; }
.settings-title { flex: none; padding: 21px 54px 21px 24px; border-bottom: 1px solid var(--border); }
.settings-title > span {
  flex: none; display: grid; place-items: center; width: 44px; height: 44px; font-size: 21px;
  color: var(--as-highlight); background: color-mix(in srgb, currentColor 10%, transparent);
  border: 1px solid color-mix(in srgb, currentColor 16%, transparent); border-radius: 12px;
}
.settings-title h2 { margin: 0; font-weight: 600; line-height: 1.3; font-size: 18px; }
.settings-title p, .settings-body p { font-size: 13px; color: var(--muted-foreground); margin: 5px 0 0; line-height: 1.5; }
.settings-body { padding: 0 24px 24px; overflow: auto; overscroll-behavior: contain; scrollbar-width: thin; }
.settings-body :deep(:focus-visible) { outline: 2px solid var(--as-highlight); outline-offset: 2px; }
section { margin-top: 22px; }
section:not(.motion-setting) > :first-child { margin-bottom: 11px; }
h3 { font-size: 14px; margin: 0; line-height: 1.5; font-weight: 600; }
.settings-row { justify-content: space-between; }
.reset-color {
  display: flex; align-items: center; gap: 6px; font: inherit; font-size: 12px; color: var(--muted-foreground);
  padding: 3px 0; border: 0; background: transparent; cursor: pointer;
}
.reset-color:hover { color: var(--as-highlight); }
.swatches { display: grid; grid-template-columns: repeat(10, 1fr); gap: 5px; }
.swatches button {
  display: grid; place-items: center; position: relative; height: 36px; border: 0;
  background: transparent; padding: 0; border-radius: 7px; cursor: pointer;
}
.swatches button::before {
  content: ''; width: 26px; height: 26px; background: var(--swatch); border-radius: 50%;
  box-shadow: inset 0 0 0 1px #0001;
}
.swatches button:hover::before { outline: 2px solid var(--border); outline-offset: 2px; }
.swatches button[aria-pressed=true]::before { outline: 2px solid var(--swatch); outline-offset: 3px; }
.swatches .anticon { position: absolute; font-size: 15px; }
.custom-color { margin-top: 14px; font-size: 13px; color: var(--muted-foreground); }
.color-field {
  display: flex; align-items: center; gap: 8px; padding: 5px 10px 5px 7px; border-radius: 8px;
  border: 1px solid var(--border); background: var(--background);
}
.color-field input { background: transparent; border: none; color: var(--foreground); padding: 0; }
.color-field input[type=color] { cursor: pointer; width: 23px; height: 23px; }
.color-field input::-webkit-color-swatch-wrapper { padding: 0; }
.color-field input::-webkit-color-swatch { border: 1px solid #0001; border-radius: 5px; }
.color-field input[type=text] { font: 13px ui-monospace, monospace; width: 8ch; text-transform: uppercase; }
.color-field:has([aria-invalid=true]) { border-color: var(--destructive); }
.motion-setting { padding-top: 20px; border-top: 1px solid var(--border); }
@media (max-width: 480px) {
  .settings-title { padding: 17px 42px 17px 16px; gap: 10px; }
  .settings-title > span { width: 36px; height: 36px; font-size: 18px; }
  .settings-title p, .settings-body p { font-size: 12px; }
  .settings-body { padding: 0 16px 18px; }
  section { margin-top: 18px; }
  .swatches { grid-template-columns: repeat(5, 1fr); gap: 8px; }
}
</style>

<style>
/* Keep functional animations inside business pages, including progress indicators. */
:root[data-shell-motion=off] :is(.demo-nav a, .demo-mobile-menu, [data-slot=sheet-overlay], .as-account-trigger,
  .as-account-menu, .as-account-menu *, .as-account-dialog, .as-account-dialog *, .fixed:has(+ .as-account-dialog)) {
  animation: none !important; transition: none !important;
}
</style>
