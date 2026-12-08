<script setup lang="ts">
import type { CollapsibleContentProps } from "reka-ui"
import { CollapsibleContent } from "reka-ui"
const props = defineProps<CollapsibleContentProps>()
</script>
<template>
  <CollapsibleContent v-bind="props" class="shadcn-collapsible-content"><slot /></CollapsibleContent>
</template>

<style scoped>
.shadcn-collapsible-content { overflow: hidden; }
.shadcn-collapsible-content[data-state="open"] { animation: collapsible-expand 240ms ease-out; }
.shadcn-collapsible-content[data-state="closed"] { animation: collapsible-collapse 200ms ease-in; }
@keyframes collapsible-expand {
  from { height: 0; opacity: 0; }
  to { height: var(--reka-collapsible-content-height); opacity: 1; }
}
@keyframes collapsible-collapse {
  from { height: var(--reka-collapsible-content-height); opacity: 1; }
  to { height: 0; opacity: 0; }
}
@media (prefers-reduced-motion: reduce) {
  .shadcn-collapsible-content[data-state] { animation: none; }
}
</style>
