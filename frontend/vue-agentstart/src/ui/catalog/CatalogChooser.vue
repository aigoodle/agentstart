<script setup lang="ts">
import { computed, ref, watch, type Component } from 'vue';
import { SearchOutlined, CheckOutlined } from '@ant-design/icons-vue';
import { Input, Spin, Alert, Tag, Modal } from '..';
import { Button } from '../shadcn/button';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '../shadcn/tabs';

export interface CatalogEntry {
  id: string;
  name: string;
  description?: string;
  category?: string;
  detail?: string;
  keywords?: string;
  disabled?: boolean;
}
const props = defineProps<{
  title: string;
  noun: string;
  icon: Component;
  items: CatalogEntry[];
  selected: string[];
  loading?: boolean;
  error?: string;
}>();
const open = defineModel<boolean>('open', { default: false });
const emit = defineEmits<{ submit: [ids: string[]] }>();
const draft = ref<string[]>([]);
const query = ref('');
const category = ref('全部');
watch(open, (value) => {
  if (value) {
    draft.value = [...new Set(props.selected)];
    query.value = '';
    category.value = '全部';
  }
}, { immediate: true });
const categories = computed(() => ['全部', ...new Set(props.items.map(item => item.category).filter((item): item is string => Boolean(item) && item !== '全部'))]);
const filtered = computed(() => {
  const keyword = query.value.trim().toLowerCase();
  return props.items.filter(item => (category.value === '全部' || item.category === category.value)
    && (!keyword || [item.name, item.description, item.detail, item.keywords].some(value => value?.toLowerCase().includes(keyword))));
});
function toggle(id: string) {
  if (props.items.find(item => item.id === id)?.disabled) return;
  draft.value = draft.value.includes(id) ? draft.value.filter(value => value !== id) : [...draft.value, id];
}
function submit() {
  if (props.loading || props.error) return;
  emit('submit', [...draft.value]);
  open.value = false;
}
</script>
<template>
  <Modal v-model:open="open" :title="title" width="720px" :ok-text="`确认选择${noun}`" cancel-text="取消" :ok-button-props="{ disabled: loading || !!error }" @ok="submit">
    <div class="catalog-chooser">
      <Input v-model:value="query" allow-clear :placeholder="`搜索${noun}名称或描述`">
        <template #prefix><SearchOutlined /></template>
      </Input>
      <Tabs v-model="category" class="catalog-catalog">
        <div class="catalog-tabs">
          <TabsList :aria-label="`${noun}分类`" class="catalog-tab-list">
            <TabsTrigger v-for="item in categories" :key="item" :value="item" class="catalog-tab">{{ item }}</TabsTrigger>
          </TabsList>
        </div>
        <TabsContent :value="category" class="catalog-panel">
          <div v-if="loading" class="catalog-state"><Spin /> 正在加载{{ noun }}目录…</div>
          <Alert v-else-if="error" type="error" :message="error" show-icon />
          <div v-else-if="!filtered.length" class="catalog-state">没有匹配的{{ noun }}</div>
          <div v-else class="catalog-list" role="group" :aria-label="`${noun}列表`">
            <Button v-for="item in filtered" :key="item.id" variant="ghost" type="button" role="checkbox" :disabled="item.disabled" :aria-checked="draft.includes(item.id)" :aria-label="item.name" class="catalog-row" :class="{ selected: draft.includes(item.id) }" @click="toggle(item.id)">
              <span class="catalog-check" aria-hidden="true"><CheckOutlined v-if="draft.includes(item.id)" /></span>
              <span class="catalog-icon"><component :is="icon" /></span>
              <span class="catalog-copy"><b>{{ item.name }}</b><small :title="item.description">{{ item.description || '暂无描述' }}</small></span>
              <span class="catalog-meta"><Tag v-if="item.category">{{ item.category }}</Tag><small v-if="item.detail">{{ item.detail }}</small></span>
            </Button>
          </div>
        </TabsContent>
      </Tabs>
      <div class="catalog-summary" aria-live="polite">已选择 {{ draft.length }} 个{{ noun }}</div>
    </div>
  </Modal>
</template>
<style scoped>
.catalog-chooser {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding-top: 10px;
}
.catalog-catalog { min-width: 0; }
.catalog-tabs { overflow-x: auto; padding: 2px; }
.catalog-tab-list { gap: 4px; justify-content: flex-start; }
.catalog-tab { min-height: 34px; padding: 6px 14px; }
.catalog-panel { margin-top: 16px; }
.catalog-list {
  max-height: 420px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: 8px;
}
.catalog-row {
  display: flex;
  width: 100%;
  height: auto;
  min-height: 76px;
  align-items: center;
  justify-content: flex-start;
  gap: 14px;
  padding: 15px 16px;
  border: 0;
  border-bottom: 1px solid var(--border);
  border-radius: 0;
  background: var(--background);
  text-align: left;
  white-space: normal;
  cursor: pointer;
}
.catalog-row:last-child { border-bottom: 0; }
.catalog-row:hover,
.catalog-row.selected {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
}
.catalog-row:focus-visible { outline: 2px solid var(--ring); outline-offset: -2px; }
.catalog-icon {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
}
.catalog-copy { display: flex; min-width: 0; flex: 1; flex-direction: column; gap: 4px; }
.catalog-copy b { overflow-wrap: anywhere; line-height: 1.5; }
.catalog-copy small {
  overflow: hidden;
  color: var(--muted-foreground);
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 1.5;
}
.catalog-meta { display: flex; max-width: 30%; align-items: flex-end; flex-direction: column; gap: 4px; }
.catalog-meta small { max-width: 100%; overflow-wrap: anywhere; color: var(--muted-foreground); }
.catalog-state { display: flex; min-height: 180px; align-items: center; justify-content: center; gap: 8px; color: var(--muted-foreground); }
.catalog-summary { text-align: right; font-size: 12px; color: var(--muted-foreground); }
.catalog-check { display: grid; place-items: center; width: 16px; height: 16px; flex-shrink: 0; border: 1px solid var(--primary); border-radius: 4px; color: var(--primary-foreground); }
.selected .catalog-check { background: var(--primary); }
</style>
