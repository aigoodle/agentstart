<script setup lang="ts">
import { RightOutlined } from '@ant-design/icons-vue'
import { useShell } from './context'
import DashboardWidget from './components/DashboardWidget.vue'
const { user, menuGroups, product, dashboard } = useShell()
const featured = new Set(dashboard.map(item => item.page.name))
const groups = menuGroups.map(group => ({
  ...group, items: group.items.filter(item => item.name !== 'Workspace' && !featured.has(item.name)),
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
    <section v-if="dashboard.length" class="summaries" aria-label="业务概览">
      <article v-for="{ page, load } in dashboard" :key="page.name">
        <h2>
          <RouterLink :to="page.path">
            <component v-if="page.icon" :is="page.icon" aria-hidden="true" />{{ page.title }}<RightOutlined aria-hidden="true" class="go" />
          </RouterLink>
        </h2>
        <DashboardWidget :load="load" />
      </article>
    </section>
    <section v-for="group in groups" :key="group.group" class="directory">
      <h2>{{ group.group }}</h2>
      <div class="links">
        <RouterLink v-for="page in group.items" :key="page.name" :to="page.path">
          <component v-if="page.icon" :is="page.icon" aria-hidden="true" />{{ page.title }}<RightOutlined aria-hidden="true" class="go" />
        </RouterLink>
      </div>
    </section>
    <p v-if="!groups.length && !dashboard.length">当前账号暂无可用的业务模块。</p>
  </div>
</template>

<style scoped>
.dashboard { max-width: 1160px; margin: auto; }
header { display: flex; align-items: center; justify-content: space-between; min-height: 132px; position: relative; overflow: hidden; border-bottom: 1px solid var(--border); }
header div { position: relative; z-index: 1; }
header svg { position: absolute; right: 0; bottom: 0; width: 44%; color: var(--as-highlight); }
p { color: var(--muted-foreground); margin: 12px 0; }
h1 { font-size: clamp(22px, 3vw, 30px); margin: 0 0 15px; }
.summaries {
  display: flex; flex-wrap: wrap;
  margin-top: 24px; gap: 1px; background: var(--border); border: 1px solid var(--border);
  border-radius: var(--radius); overflow: hidden;
}
article { flex: 1 1 270px; min-width: 0; box-sizing: border-box; padding: 20px; background: var(--card); }
article h2 { margin: 0 0 17px; font-size: 16px; font-weight: 600; }
article a:hover { color: var(--as-highlight); }
.directory { display: grid; grid-template-columns: 120px 1fr; align-items: baseline; padding: 18px 0; border-bottom: 1px solid var(--border); }
.directory h2 { font-size: 14px; color: var(--muted-foreground); font-weight: 500; }
.links { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(208px,100%),1fr)); gap: 10px; }
a { display: flex; align-items: center; gap: 12px; color: var(--foreground); text-decoration: none; }
.links a { padding: 14px; background: var(--card); border: 1px solid var(--border); border-radius: var(--radius); }
.links a:hover { border-color: var(--as-highlight); }
a:focus-visible { outline: 2px solid var(--ring); outline-offset: 2px; }
a .anticon { color: var(--as-highlight); font-size: 19px; }
a .go { font-size: 11px; margin-left: auto; color: var(--muted-foreground); }
@media(max-width: 800px) { .directory { display: block; } }
@media(max-width: 600px) {
  header { min-height: 100px; }
  .summaries { margin-top: 16px; }
  article { padding: 16px; }
}
</style>
