<script setup lang="ts">
import { BookOpen, Ellipsis, FileText, FolderOpen, Layers, Pencil, Settings, Trash2 } from '@lucide/vue';
import { DropdownMenu, DropdownMenuTrigger, DropdownMenuContent, DropdownMenuItem, DropdownMenuSeparator } from '../../ui/shadcn/dropdown-menu';

/**
 * DatasetCardGrid — Dify-parity knowledge-base list card grid.
 *
 * Emits `create` and `open(dataset)` — the host renders whichever surface it
 * wants for those (KnowledgeHubApp uses the wizard + drawer). Header slot
 * carries the search + filter row so hosts can extend if needed.
 *
 * Delete lives inside a "⋯" popup menu in the card footer (not a top-right X)
 * — destructive actions should require intent, not a mis-hover.
 */
import { computed, ref } from 'vue';

import { Button, Card, Empty, Tag } from '../../ui';
import { useKhI18n } from '../i18n';
import type { DatasetCardItem } from '../types';

interface Props {
  datasets: DatasetCardItem[];
  /** Keyword filter (v-model'd from the parent search input). */
  keyword?: string;
  /** Show the leading "+新建" placeholder card. */
  showCreateCard?: boolean;
  disabledReason?: string;
}

const props = withDefaults(defineProps<Props>(), {
  keyword: '',
  showCreateCard: true,
});

const emit = defineEmits<{
  (e: 'create'): void;
  (e: 'open', dataset: DatasetCardItem): void;
  (e: 'settings', dataset: DatasetCardItem): void;
  (e: 'edit-info', dataset: DatasetCardItem): void;
  (e: 'delete', dataset: DatasetCardItem): void;
}>();

const { t } = useKhI18n();

function fromNow(iso?: string): string {
  if (!iso) return '';
  const t = new Date(iso).getTime();
  if (Number.isNaN(t)) return '';
  const diff = (Date.now() - t) / 1000;
  if (diff < 60) return '刚刚';
  if (diff < 3600) return `${Math.floor(diff / 60)} 分钟前`;
  if (diff < 86_400) return `${Math.floor(diff / 3600)} 小时前`;
  if (diff < 86_400 * 30) return `${Math.floor(diff / 86_400)} 天前`;
  return new Date(iso).toLocaleDateString('zh-CN');
}

const filtered = computed(() => {
  const q = (props.keyword ?? '').trim().toLowerCase();
  if (!q) return props.datasets;
  return props.datasets.filter(
    (d) =>
      d.name.toLowerCase().includes(q) ||
      (d.description ?? '').toLowerCase().includes(q),
  );
});

// -------- popup menu state
const openMenuId = ref<string | null>(null);
function closeMenu() {
  openMenuId.value = null;
}
function onMenuOpen(d: DatasetCardItem) {
  closeMenu();
  emit('open', d);
}
function onMenuSettings(d: DatasetCardItem) {
  closeMenu();
  emit('settings', d);
}
function onMenuDelete(d: DatasetCardItem) {
  closeMenu();
  emit('delete', d);
}

</script>

<template>
  <div class="kh-cards as-management-grid">
    <!-- +新建 -->
    <Card
      v-if="showCreateCard"
      variant="create"
      :title="t('card.createTitle')"
      :subtitle="t('card.createSubtitle')"
      interactive
      :disabled="!!disabledReason"
      @click="emit('create')"
    ></Card>

    <Card variant="management"
      v-for="d in filtered"
      :key="d.id"
      class="kh-card"
      :title="d.name"
      :description="d.description || undefined"
      @click="emit('open', d)"
    >
      <template #icon>
        <BookOpen />
      </template>

      <template #subtitle>
        <Tag :color="d.indexingTechnique === 'ECONOMY' ? undefined : 'blue'">
          {{ d.indexingTechnique === 'ECONOMY' ? '经济' : '高质量' }}
        </Tag>
        <span>· {{ fromNow(d.updatedAt) || '刚刚' }}</span>
      </template>

      <template #meta>
        <span class="kh-card-foot-item" :title="`${d.documentCount ?? 0} 个文档`">
          <FileText :size="14" />{{ d.documentCount ?? 0 }} {{ t('card.docs') }}
        </span>
        <span class="kh-card-foot-item" :title="`${d.segmentCount ?? 0} 个片段`">
          <Layers :size="14" />{{ d.segmentCount ?? 0 }} {{ t('card.chunks') }}
        </span>
      </template>

      <template #badge>
        <DropdownMenu :open="openMenuId === d.id" @update:open="openMenuId = $event ? d.id : null">
          <DropdownMenuTrigger as-child>
            <Button type="text" size="small" :aria-label="`${d.name} 更多操作`" @click.stop><Ellipsis /></Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuItem @select="onMenuOpen(d)"><FolderOpen />{{ t('card.open') }}</DropdownMenuItem>
            <DropdownMenuItem @select="closeMenu(); emit('edit-info', d)"><Pencil />编辑基本信息</DropdownMenuItem>
            <DropdownMenuItem @select="onMenuSettings(d)"><Settings />{{ t('card.settings') }}</DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem class="text-destructive" @select="onMenuDelete(d)"><Trash2 />{{ t('card.delete') }}</DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </template>
    </Card>
  </div>
  <div v-if="keyword && !filtered.length" class="as-management-empty">
    <Empty description="没有找到匹配的知识库" />
  </div>
</template>

<style scoped>
.kh-card-foot-item + .kh-card-foot-item { margin-left: 10px; }
.kh-card-foot-item { display: inline-flex; align-items: center; gap: 4px; }
</style>
