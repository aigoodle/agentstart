<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { BookOutlined } from '@ant-design/icons-vue';
import { createAgentStartClient, type SkillEntity } from '../client';
import { useAgentStartClient } from '../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../config';
import CatalogChooser from '../ui/catalog/CatalogChooser.vue';
import CatalogSelection from '../ui/catalog/CatalogSelection.vue';

defineProps<{ disabled?: boolean; title?: string }>();
const model = defineModel<string[]>({ default: () => [] });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
const skills = ref<SkillEntity[]>([]);
const open = ref(false);
const loading = ref(false);
const error = ref('');
const items = computed(() => skills.value.map(skill => ({
  id: skill.id, name: skill.name, description: skill.description,
  detail: `v${skill.version ?? 1}`, keywords: skill.code,
})));
const selected = computed(() => model.value.map(id => {
  const skill = items.value.find(item => item.id === id);
  return skill ?? { id, name: id };
}));
async function load() {
  loading.value = true;
  error.value = '';
  try { skills.value = await client.skills.list('PUBLISHED'); }
  catch (e: any) { error.value = e?.message ?? '技能目录加载失败'; }
  finally { loading.value = false; }
}
function choose() { open.value = true; void load(); }
function remove(id: string) { model.value = model.value.filter(value => value !== id); }
onMounted(load);
</script>
<template>
  <div class="skill-select">
    <CatalogSelection :title="title" noun="技能" :icon="BookOutlined" :items="selected" :disabled="disabled" @choose="choose" @remove="remove"><template #title-extra><slot name="title-extra" /></template></CatalogSelection>
    <small v-if="loading">正在加载技能…</small>
    <small v-else-if="error" class="error">{{ error }}</small>
    <small v-else>运行时会把已发布技能的业务规范追加到 Agent 系统提示词。</small>
    <CatalogChooser v-model:open="open" title="选择技能" noun="技能" :icon="BookOutlined" :items="items" :selected="model" :loading="loading" :error="error" @submit="model = $event" />
  </div>
</template>
<style scoped>
.skill-select small { display: block; margin-top: 8px; color: var(--muted-foreground); }
.skill-select .error { color: var(--destructive); }
</style>
