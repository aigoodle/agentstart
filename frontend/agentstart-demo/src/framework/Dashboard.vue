<script setup lang="ts">
import { RightOutlined } from '@ant-design/icons-vue'
import { useShell } from './context'
const { user, menuGroups, product } = useShell()
const groups = menuGroups.map(group => ({
  ...group, items: group.items.filter(item => item.name !== 'Workspace'),
})).filter(group => group.items.length)
</script>

<template>
  <div class="dashboard">
    <header>
      <div><p>{{ product.name }}</p><h1>你好，{{ user.realName || user.username }}</h1></div>
      <svg viewBox="0 0 380 128" fill="none" aria-hidden="true">
        <path v-for="n in 26" :key="n" :opacity="n / 34" stroke="currentColor"
          :d="'M0 130 Q100 ' + (n*6-70) + ' 220 70 T400 ' + (n*6-42)" />
      </svg>
    </header>
    <section v-for="group in groups" :key="group.group">
      <h2>{{ group.group }}</h2>
      <div class="links">
        <RouterLink v-for="page in group.items" :key="page.name" :to="page.path">
          <component v-if="page.icon" :is="page.icon" />{{ page.title }}<RightOutlined class="go" />
        </RouterLink>
      </div>
    </section>
    <p v-if="!groups.length">当前账号暂无可用的业务模块。</p>
  </div>
</template>

<style scoped>
.dashboard { max-width: 1160px; margin: auto; }
header { display: flex; align-items: center; justify-content: space-between; min-height: 132px; position: relative; overflow: hidden; border-bottom: 1px solid var(--border); }
header div { position: relative; z-index: 1; }
header svg { position: absolute; right: 0; bottom: 0; width: 44%; color: var(--as-highlight); }
p { color: var(--muted-foreground); margin: 12px 0; }
h1 { font-size: clamp(22px, 3vw, 30px); margin: 0 0 15px; }
section { display: grid; grid-template-columns: 140px 1fr; align-items: baseline; padding: 18px 0; border-bottom: 1px solid var(--border); }
h2 { font-size: 14px; color: var(--muted-foreground); font-weight: 500; }
.links { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(208px,100%),1fr)); gap: 10px; }
a { display: flex; align-items: center; gap: 14px; padding: 18px; color: var(--foreground); background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); text-decoration: none; }
a:hover { border-color: var(--as-highlight); }
a .anticon { color: var(--as-highlight); font-size: 19px; }
a .go { font-size: 11px; margin-left: auto; color: var(--muted-foreground); }
@media(max-width: 800px) { section { display: block; } }
</style>
