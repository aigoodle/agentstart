<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  ArrowRightOutlined, EllipsisOutlined, ExportOutlined, LogoutOutlined,
  SafetyCertificateOutlined, SettingOutlined,
} from '@ant-design/icons-vue'
import {
  UiButton, UiDialog, UiDialogContent, UiDialogDescription, UiDialogTitle, UiDropdownMenu,
  UiDropdownMenuContent, UiDropdownMenuItem, UiDropdownMenuTrigger,
} from 'vue-agent-start/shell'
import AppearanceSettings from './AppearanceSettings.vue'
import { useShell } from '../context'

const { product, user, logout } = useShell()
const name = user.realName?.trim() || user.username?.trim() || '我的账户'
const initial = Array.from(name)[0]
const avatarFailed = ref(false)
const showAvatar = computed(() => user.avatar && !avatarFailed.value)
const isMock = __USE_MOCK__
const trigger = ref<HTMLButtonElement>()
const menuOpen = ref(false)
const dialogOpen = ref(false)
const panel = ref<'settings' | 'logout'>('settings')
const now = ref(new Date())

watch(menuOpen, (visible, _, onCleanup) => {
  if (!visible) return
  now.value = new Date()
  const timer = window.setInterval(() => { now.value = new Date() }, 1000)
  onCleanup(() => window.clearInterval(timer))
})

function show(next: typeof panel.value) {
  panel.value = next
  dialogOpen.value = true
}

function onMenuClose(event: Event) {
  // When an item opens a dialog, leave focus with that dialog.
  if (dialogOpen.value) event.preventDefault()
}

function onDialogOpen(event: Event) {
  if (panel.value !== 'settings' || !(event.target instanceof HTMLElement)) return
  const active = event.target.querySelector<HTMLElement>('button[aria-pressed="true"]')
  if (active) {
    event.preventDefault()
    active.focus({ preventScroll: true })
  }
}
</script>

<template>
  <footer class="as-account-footer">
    <UiDropdownMenu v-model:open="menuOpen">
      <UiDropdownMenuTrigger as-child>
        <button ref="trigger" type="button" class="as-account-trigger" :aria-label="`打开账户菜单，${name}`" :title="name">
          <span class="as-account-avatar" aria-hidden="true">
            <img v-if="showAvatar" :src="user.avatar" alt="" @error="avatarFailed = true" />
            <template v-else>{{ initial }}</template>
          </span>
          <span class="as-account-identity">
            <strong>{{ name }}</strong>
            <small><i :class="{ mock: isMock }" />{{ isMock ? '模拟数据' : '后端模式' }}</small>
          </span>
          <EllipsisOutlined aria-hidden="true" />
        </button>
      </UiDropdownMenuTrigger>

      <UiDropdownMenuContent side="top" align="start" :side-offset="10" :collision-padding="10"
        class="as-account-menu" @close-auto-focus="onMenuClose">
        <div class="as-account-profile">
          <span class="as-account-avatar" aria-hidden="true">
            <img v-if="showAvatar" :src="user.avatar" alt="" @error="avatarFailed = true" />
            <template v-else>{{ initial }}</template>
          </span>
          <div class="as-account-identity">
            <strong :title="name">{{ name }}</strong>
            <small :title="user.username">{{ user.username }}</small>
          </div>
        </div>
        <div class="as-account-space">
          <SafetyCertificateOutlined aria-hidden="true" />
          <span :title="product.name">{{ product.name }} 工作空间</span>
          <time :title="now.toLocaleDateString('zh-CN')">{{ now.toLocaleTimeString('zh-CN', { hour12: false }) }}</time>
        </div>
        <UiDropdownMenuItem class="as-account-action" aria-label="设置" @select="show('settings')">
          <SettingOutlined aria-hidden="true" />
          <span>设置<small>外观、主题色与界面动效</small></span>
          <ArrowRightOutlined aria-hidden="true" />
        </UiDropdownMenuItem>
        <div class="as-account-divider" role="separator" />
        <UiDropdownMenuItem class="as-account-action as-account-exit" @select="show('logout')">
          <LogoutOutlined aria-hidden="true" />退出登录<ExportOutlined aria-hidden="true" />
        </UiDropdownMenuItem>
      </UiDropdownMenuContent>
    </UiDropdownMenu>

    <UiDialog v-model:open="dialogOpen">
      <UiDialogContent class="as-account-dialog" :class="{ 'as-logout-dialog': panel === 'logout' }"
        @open-auto-focus="onDialogOpen" @close-auto-focus.prevent="trigger?.focus()">
        <AppearanceSettings v-if="panel === 'settings'" />
        <template v-else>
          <UiDialogTitle>退出登录</UiDialogTitle>
          <UiDialogDescription>确定退出「{{ name }}」吗？下次使用需重新登录。</UiDialogDescription>
          <div class="as-logout-buttons">
            <UiButton variant="outline" @click="dialogOpen = false">取消</UiButton>
            <UiButton variant="destructive" @click="logout">退出登录</UiButton>
          </div>
        </template>
      </UiDialogContent>
    </UiDialog>
  </footer>
</template>

<style>
/* The menu and dialog are portalled to the document by the shared UI library. */
.as-account-footer {
  flex: none; border-top: 1px solid var(--border); padding: 10px 12px max(10px, env(safe-area-inset-bottom));
}
.as-account-trigger, .as-account-profile { display: flex; gap: 11px; align-items: center; }
.as-account-trigger {
  width: 100%; padding: 9px 10px; border: none; border-radius: var(--radius); text-align: left;
  color: var(--foreground); background: transparent; font: inherit; cursor: pointer;
  transition: background-color .16s;
}
.as-account-trigger:is(:hover, [aria-expanded=true]) { background: var(--accent); }
.as-account-trigger:focus-visible { outline: 2px solid var(--as-highlight); outline-offset: 2px; }
.as-account-trigger > .anticon { font-size: 19px; color: var(--muted-foreground); }
.as-account-avatar {
  display: grid; place-items: center; flex: none; width: 36px; height: 36px; overflow: hidden;
  border-radius: 50%; color: var(--as-highlight); font-size: 15px; font-weight: 600;
  background: color-mix(in srgb, var(--as-highlight) 12%, var(--card));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--as-highlight) 22%, transparent);
}
.as-account-avatar img { width: 100%; height: 100%; object-fit: cover; }
.as-account-identity { flex: 1; min-width: 0; }
.as-account-identity > *, .as-account-space > span:nth-child(2) {
  display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis;
}
.as-account-identity strong { font-weight: 600; line-height: 1.4; }
.as-account-identity small, .as-account-action small {
  display: block; color: var(--muted-foreground); font-weight: 400; font-size: 12px; line-height: 1.4; margin-top: 3px;
}
.as-account-identity i {
  display: inline-block; vertical-align: 2px; width: 6px; height: 6px; margin-right: 6px; border-radius: 50%; background: #1dc899;
}
.as-account-identity i.mock { background: #e69c36; }
.as-account-menu {
  width: min(300px, calc(100vw - 24px)); overflow: auto;
  max-height: var(--reka-dropdown-menu-content-available-height, calc(100dvh - 24px));
  padding: 10px; font: 14px var(--as-font-family); color: var(--foreground); border-radius: 14px;
  border: 1px solid color-mix(in srgb, var(--as-highlight) 20%, var(--border));
  background: radial-gradient(ellipse at 0 0, color-mix(in srgb, var(--as-highlight) 9%, transparent), transparent 56%), var(--popover);
  box-shadow: 0 18px 50px #0003, 0 3px 12px #0001;
}
.as-account-profile { padding: 10px 10px 0; font-size: 16px; }
.as-account-profile .as-account-avatar {
  width: 44px; height: 44px; color: var(--primary-foreground); font-size: 18px;
  background: linear-gradient(135deg, var(--primary), color-mix(in srgb, var(--primary) 65%, #172b48));
}
.as-account-space {
  display: flex; align-items: center; gap: 6px; padding: 16px 0 14px; margin: 0 10px 7px;
  color: var(--muted-foreground); font-size: 12px; border-bottom: 1px solid var(--border);
}
.as-account-space .anticon { color: var(--as-highlight); font-size: 14px; }
.as-account-space time { margin-left: auto; font-variant-numeric: tabular-nums; }
.as-account-action {
  display: flex; align-items: center; gap: 11px; padding: 10px; font-weight: 500; font-size: 14px;
  cursor: pointer; border-radius: 9px; color: var(--foreground); line-height: 1.4;
}
.as-account-action > .anticon:first-child {
  display: grid; place-items: center; width: 32px; height: 32px; font-size: 17px;
  border-radius: 8px; color: var(--as-highlight); background: color-mix(in srgb, currentColor 10%, transparent);
}
.as-account-action > .anticon:last-child { margin-left: auto; color: var(--muted-foreground); }
.as-account-action:is(:hover, [data-highlighted]) { background: var(--accent); }
.as-account-divider { height: 1px; background: var(--border); margin: 6px 10px; }
.as-account-exit, .as-account-exit > .anticon:first-child { color: color-mix(in srgb, #e3424b 79%, var(--foreground)); }
.as-account-exit:is(:hover, [data-highlighted]) { background: color-mix(in srgb, currentColor 9%, transparent); }
.as-account-dialog {
  z-index: 1301; width: min(540px, calc(100vw - 24px)); max-width: none; max-height: calc(100dvh - 32px);
  display: flex; flex-direction: column; gap: 0; padding: 0; border-radius: 16px; overflow: hidden;
  font: 14px var(--as-font-family); color: var(--foreground); background: var(--popover);
  box-shadow: 0 20px 80px #0004;
}
.fixed:has(+ .as-account-dialog) { z-index: 1300; background: rgb(2 9 19 / 48%); backdrop-filter: blur(5px); }
.as-account-dialog [data-slot=dialog-close] {
  display: grid; place-items: center; width: 32px; height: 32px; background: transparent;
  color: var(--muted-foreground); border: none; cursor: pointer; border-radius: 8px;
}
.as-account-dialog [data-slot=dialog-close]:hover { background: var(--accent); color: var(--foreground); }
.as-logout-dialog { width: min(410px, calc(100vw - 24px)); gap: 18px; padding: 24px; overflow: auto; }
.as-logout-dialog :is(h2, p) { margin: 0; overflow-wrap: anywhere; }
.as-logout-dialog p { line-height: 1.65; color: var(--muted-foreground); }
.as-logout-buttons { display: flex; justify-content: end; gap: 10px; }
</style>
