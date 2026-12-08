<script setup lang="ts">
import { Button } from '../../ui/shadcn/button';
import { Pagination, PaginationContent, PaginationItem, PaginationEllipsis, PaginationPrevious, PaginationNext } from '../../ui/shadcn/pagination';
import { ShadcnSelect } from '../../ui/components/ShadcnSelect';
defineProps<{ page: number; pageSize: number; total: number; loading?: boolean }>();
const emit = defineEmits<{ 'page-change': [page: number]; 'page-size-change': [size: number] }>();
</script>
<template>
  <div class="channel-pagination">
    <span class="channel-pagination-total" aria-live="polite">共 {{ total }} 条</span>
    <div class="channel-page-size"><ShadcnSelect :value="pageSize" aria-label="每页条数" :disabled="loading" @change="emit('page-size-change', Number(($event.target as HTMLSelectElement).value))">
      <option :value="10">10 条/页</option><option :value="20">20 条/页</option><option :value="50">50 条/页</option>
    </ShadcnSelect></div>
    <Pagination :page="page" :total="total" :items-per-page="pageSize" :sibling-count="0" show-edges :disabled="loading" aria-label="记录分页" @update:page="emit('page-change', $event)">
      <PaginationContent v-slot="{ items }" class="channel-pagination-pages">
        <PaginationPrevious as-child><Button variant="outline" size="sm" aria-label="上一页">‹</Button></PaginationPrevious>
        <template v-for="(item, index) in items" :key="index">
          <PaginationItem v-if="item.type === 'page'" :value="item.value" as-child>
            <Button :variant="item.value === page ? 'default' : 'outline'" size="sm" :aria-label="`第 ${item.value} 页`">{{ item.value }}</Button>
          </PaginationItem>
          <PaginationEllipsis v-else :index="index" class="channel-pagination-ellipsis">…</PaginationEllipsis>
        </template>
        <PaginationNext as-child><Button variant="outline" size="sm" aria-label="下一页">›</Button></PaginationNext>
      </PaginationContent>
    </Pagination>
  </div>
</template>
<style scoped>
.channel-pagination { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; color: var(--as-text-secondary); font-size: 12px; padding: 12px 16px; border-top: 1px solid var(--as-border); background: var(--as-bg); flex-shrink: 0; }
.channel-pagination-total { margin-right: auto; }
.channel-page-size { width: 104px; flex: 0 0 104px; }
.channel-page-size :deep(button) { height: 30px; font-size: 12px; }
.channel-pagination-pages { display: flex; align-items: center; gap: 4px; }
.channel-pagination-pages :deep(button) { min-width: 30px; height: 30px; padding-inline: 8px; }
.channel-pagination-ellipsis { padding-inline: 3px; }
@media (max-width: 480px) { .channel-pagination { gap: 8px; } .channel-pagination > nav { flex-basis: 100%; display: flex; justify-content: center; } }
</style>
