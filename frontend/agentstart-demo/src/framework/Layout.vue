<script setup lang="ts">
import { UiButton, UiInput, UiSheet, UiSheetContent, UiSheetTitle } from 'vue-agent-start/shell'
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { LogoutOutlined, MenuOutlined, RightOutlined, SearchOutlined } from '@ant-design/icons-vue'
import Navigation from './components/Navigation.vue'
import PreferencesDrawer from './components/PreferencesDrawer.vue'
import ThemeToggle from './components/ThemeToggle.vue'
import VisualModeToggle from './components/VisualModeToggle.vue'
import { useShell } from './context'

const { menuGroups, product, user, logout } = useShell()
const route = useRoute()
const router = useRouter()
const mobileMenu = ref(false)
const search = ref('')
const searchFocused = ref(false)
const searchResults = computed(() => {
  const keyword = search.value.trim().toLowerCase()
  if (!keyword) return []
  return menuGroups.flatMap(group => group.items
    .filter(item => item.title.toLowerCase().includes(keyword) || item.path.includes(keyword))
    .map(item => ({ ...item, group: group.group })))
})
function goto(path?: string) {
  if (!path) return
  search.value = ''
  router.push(path)
}
const isMock = __USE_MOCK__
const now = ref(new Date())
const timer = window.setInterval(() => (now.value = new Date()), 1000)
onBeforeUnmount(() => window.clearInterval(timer))
</script>

<template>
  <div class="demo-shell">
    <aside class="demo-sidebar">
      <RouterLink class="brand" to="/workspace">
        <img v-if="product.logo" :src="product.logo" width="32" alt="" />
        <svg v-else viewBox="0 0 40 40" fill="none" aria-hidden="true">
          <path d="m20 1 18 10v7L20 8 2 18v-7Z" fill="currentColor"/>
          <path d="m2 22 18-10 18 10v7L20 19 2 29Z" fill="currentColor" opacity=".72"/>
          <path d="m7 31 13-7 13 7-13 8Z" fill="currentColor"/>
        </svg>
        <span>{{ product.name }}</span>
      </RouterLink>
      <Navigation class="side-menu" />
      <component :is="product.overrides?.sidebarFooter" v-if="product.overrides?.sidebarFooter" />
      <footer>
        <span class="connection"><i :class="{ mock: isMock }"></i>{{ isMock ? '模拟数据' : '后端模式' }}</span>
        <time :title="now.toLocaleDateString('zh-CN')">{{ now.toLocaleTimeString('zh-CN', { hour12: false }) }}</time>
      </footer>
    </aside>

    <div class="demo-workspace">
      <header class="demo-bar">
        <UiButton variant="ghost" size="icon-sm" class="mobile-nav" aria-label="打开导航" @click="mobileMenu = true">
          <MenuOutlined />
        </UiButton>
        <div class="crumb">
          <span>{{ route.meta.group }}</span><RightOutlined /><strong>{{ route.meta.title }}</strong>
        </div>
        <div class="module-search" @focusin="searchFocused = true"
          @focusout="!($event.currentTarget as HTMLElement).contains($event.relatedTarget as Node) && (searchFocused = false)"
          @keydown.esc="search = ''">
          <SearchOutlined />
          <UiInput v-model="search" aria-label="搜索功能模块" placeholder="搜索功能模块" @keydown.enter="goto(searchResults[0]?.path)" />
          <div v-if="searchFocused && search.trim()" class="search-pop">
            <button v-for="item in searchResults" :key="item.path" type="button" @click="goto(item.path)">
              <component v-if="item.icon" :is="item.icon" />{{ item.title }}<small>{{ item.group }}</small>
            </button>
            <span v-if="!searchResults.length">没有匹配的模块</span>
          </div>
        </div>
        <VisualModeToggle />
        <ThemeToggle class="bar-icon" />
        <PreferencesDrawer class="bar-icon" />
        <span class="account">{{ user.realName }}</span>
        <UiButton variant="ghost" size="icon-sm" class="bar-icon" title="退出登录" aria-label="退出登录" @click="logout">
          <LogoutOutlined />
        </UiButton>
      </header>
      <main class="demo-content">
        <RouterView />
      </main>
    </div>
    <UiSheet v-model:open="mobileMenu">
      <UiSheetContent side="left" show-close class="demo-mobile-menu" :aria-describedby="undefined">
        <UiSheetTitle class="mobile-title">{{ product.name }}</UiSheetTitle>
        <Navigation @navigate="mobileMenu = false" />
      </UiSheetContent>
    </UiSheet>
  </div>
</template>

<style scoped>
.demo-shell {
  display: flex;
  height: 100%;
  background: var(--muted);
  color: var(--foreground);
  font-family: var(--as-font-family);
  font-size: 14px;
}
.demo-sidebar, .demo-workspace { display: flex; flex-direction: column; min-height: 0; }
.demo-sidebar {
  width: 224px;
  flex: none;
  border-right: 1px solid var(--border);
  background: var(--background);
}
.side-menu { flex: 1; min-height: 0; }
.brand, .demo-bar {
  display: flex;
  align-items: center;
  height: 68px;
  flex: none;
  border-bottom: 1px solid var(--border);
}
.brand {
  color: var(--foreground);
  text-decoration: none;
  padding: 0 24px;
  gap: 11px;
  font-family: "Segoe UI", system-ui, sans-serif;
  font-size: 21px;
  font-weight: 700;
  letter-spacing: -.6px;
}
.brand:focus-visible { outline: 2px solid var(--as-highlight); outline-offset: -3px; }
.brand svg { width: 33px; height: 33px; color: var(--as-highlight); }
[data-visual='tech'] .brand svg { filter: drop-shadow(0 0 9px color-mix(in srgb, var(--as-highlight) 28%, transparent)); }
footer, .connection { display: flex; align-items: center; gap: 9px; }
footer {
  justify-content: space-between;
  padding: 18px 22px;
  color: var(--muted-foreground);
  border-top: 1px solid var(--border);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.connection i { width: 7px; height: 7px; border-radius: 50%; background: #1dc899; }
.connection i.mock { background: #e69c36; }
.demo-workspace { flex: 1; min-width: 0; }
.demo-content { flex: 1; min-height: 0; overflow: auto; }
.demo-content > :not(.demo-page-surface) { padding: var(--as-page-space); }
[data-visual='tech'] .demo-content {
  background: radial-gradient(ellipse at 74% 0%, color-mix(in srgb, var(--as-highlight) 8%, transparent), transparent 58%);
}
.demo-bar { padding: 0 var(--as-page-space); gap: 12px; background: var(--background); z-index: 5; }
.crumb { display: flex; align-items: center; gap: 12px; margin-right: auto; color: var(--muted-foreground); white-space: nowrap; }
.crumb strong { color: var(--foreground); font-weight: 500; }
.crumb .anticon { font-size: 10px; }
.bar-icon { color: var(--muted-foreground); width: 34px; height: 34px; font-size: 18px; }
.bar-icon:hover { color: var(--foreground); }
.bar-icon :deep(svg) { width: 18px; height: 18px; }
.module-search { position: relative; width: clamp(170px, 17vw, 300px); margin-right: 8px; }
.module-search > .anticon { position: absolute; top: 11px; left: 12px; color: var(--muted-foreground); }
.module-search > input { padding-left: 36px; font-size: 13px; border: 1px solid var(--border); background: var(--muted); color: var(--foreground); box-shadow: none; }
.module-search > input:focus { border-color: var(--as-highlight); }
.search-pop {
  position: absolute;
  top: 42px;
  right: 0;
  min-width: 260px;
  padding: 6px;
  border-radius: var(--radius);
  background: var(--popover);
  border: 1px solid var(--border);
  box-shadow: 0 12px 32px rgb(0 0 0 / 16%);
}
.search-pop button, .search-pop > span {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 10px;
  padding: 10px;
  border-radius: 5px;
  border: 0;
  background: transparent;
  font: inherit;
  color: inherit;
}
.search-pop small { margin-left: auto; color: var(--muted-foreground); }
.search-pop button:hover { background: var(--accent); cursor: pointer; }
.mobile-nav { display: none; }
.account, .brand span { max-width: 136px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.account { font-size: 13px; margin-left: 8px; }
:global(.demo-mobile-menu) { padding: 0; width: min(280px, 85vw); overflow-y: auto; font-family: var(--as-font-family); }
.mobile-title { margin: 20px 28px 0; font-size: 20px; }
@media (max-width: 1080px) {
  .demo-sidebar { width: 194px; }
  .demo-bar { gap: 6px; }
}
@media (max-width: 920px) {
  .demo-sidebar { display: none; }
  .mobile-nav { display: inline-flex; }
  .demo-bar { height: 58px; }
}
@media (max-width: 710px) {
  .account, .module-search, .crumb > :not(strong) { display: none; }
  .demo-bar { padding: 0 10px; }
}
@media (max-width: 380px) {
  .demo-bar { gap: 2px; padding: 0 5px; }
  .crumb { font-size: 13px; }
}
</style>
