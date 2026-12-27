<script setup lang="ts">
import { UiButton, UiInput, UiSheet, UiSheetContent, UiSheetTitle } from 'vue-agent-start/shell'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { MenuOutlined, RightOutlined, SearchOutlined } from '@ant-design/icons-vue'
import Navigation from './components/Navigation.vue'
import AccountMenu from './components/AccountMenu.vue'
import { useShell } from './context'

const { menuGroups, product } = useShell()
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
      <AccountMenu />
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
      </header>
      <main class="demo-content">
        <RouterView />
      </main>
    </div>
    <UiSheet v-model:open="mobileMenu">
      <UiSheetContent side="left" show-close class="demo-mobile-menu" :aria-describedby="undefined">
        <UiSheetTitle class="mobile-title">{{ product.name }}</UiSheetTitle>
        <Navigation class="side-menu" @navigate="mobileMenu = false" />
        <AccountMenu />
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
.demo-workspace { flex: 1; min-width: 0; }
.demo-content { flex: 1; min-height: 0; overflow: auto; }
.demo-content > :not(.demo-page-surface) { padding: var(--as-page-space); }
[data-visual='tech'] .demo-content {
  background: radial-gradient(ellipse at 74% 0%, color-mix(in srgb, var(--as-highlight) 8%, transparent), transparent 58%);
}
.demo-bar { padding: 0 var(--as-page-space); gap: 12px; background: var(--background); z-index: 5; }
.crumb { display: flex; align-items: center; gap: 12px; margin-right: auto; min-width: 0; color: var(--muted-foreground); white-space: nowrap; }
.crumb strong { color: var(--foreground); font-weight: 500; text-overflow: ellipsis; overflow: hidden; }
.crumb .anticon { font-size: 10px; }
.module-search { position: relative; flex: none; width: clamp(220px, 20vw, 320px); }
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
.brand span { max-width: 136px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
:global(.demo-mobile-menu) {
  display: flex; flex-direction: column; gap: 0; overflow: hidden; padding: 0;
  width: min(280px, 85vw); font: 14px var(--as-font-family); color: var(--foreground);
}
.mobile-title { margin: 18px 48px 0 28px; font-size: 20px; line-height: 1.2; overflow-wrap: anywhere; }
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
  .crumb > :not(strong) { display: none; }
  .module-search { width: clamp(138px, 44vw, 220px); }
  .demo-bar { padding: 0 10px; }
}
@media (max-width: 380px) {
  .demo-bar { gap: 2px; padding: 0 5px; }
  .crumb { font-size: 13px; }
}
</style>
