<script setup lang="ts">
import { useRoute } from 'vue-router'
import { menuGroups } from '../router'
const route = useRoute()
const emit = defineEmits<{ navigate: [] }>()
</script>

<template>
  <nav class="demo-nav" aria-label="主导航">
    <section v-for="group in menuGroups" :key="group.group">
      <h2>{{ group.group }}</h2>
      <template v-for="item in group.items" :key="item.path">
        <RouterLink v-if="!item.hidden" :to="item.path" :title="item.title"
          :class="{ active: (route.meta.activePath ?? route.path) === (item.activePath ?? item.path) }"
          @click="emit('navigate')">
          <component :is="item.icon" aria-hidden="true" />
          {{ item.title }}
        </RouterLink>
      </template>
    </section>
  </nav>
</template>

<style scoped>
.demo-nav { padding: 22px 14px; overflow-y: auto; }
h2 {
  margin: 0 14px 8px;
  color: var(--muted-foreground);
  font-size: 12px;
  font-weight: 500;
}
a {
  display: flex;
  align-items: center;
  gap: 12px;
  height: 42px;
  padding: 0 14px;
  margin-block: 3px;
  border-radius: var(--radius);
  text-decoration: none;
  color: color-mix(in srgb, var(--foreground) 75%, var(--muted-foreground));
  font-size: 14px;
  transition: color .16s, background-color .16s;
}
a .anticon { font-size: 17px; color: var(--muted-foreground); }
a:is(:hover, .active) .anticon { color: var(--as-highlight); }
section:has(a.active) h2 { color: var(--foreground); font-weight: 600; }
section + section { border-top: 1px solid var(--card-divider); padding-top: 15px; margin-top: 15px; }
a:hover { background: var(--accent); }
a:focus-visible { outline: 2px solid var(--as-highlight); }
a.active {
  color: var(--as-highlight);
  font-weight: 600;
  background: color-mix(in srgb, currentColor 11%, transparent);
}
[data-visual='tech'] a.active {
  background: linear-gradient(90deg, color-mix(in srgb, currentColor 18%, transparent), color-mix(in srgb, currentColor 5%, transparent));
  box-shadow: inset 3px 0 currentColor;
  border-radius: 3px 8px 8px 3px;
}
@media (max-height: 805px) {
  section + section { margin-top: 10px; padding-top: 10px; }
  a { height: 37px; }
}
</style>
