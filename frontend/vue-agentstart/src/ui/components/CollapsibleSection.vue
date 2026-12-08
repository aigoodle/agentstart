<script setup lang="ts">
import type { HTMLAttributes } from 'vue';
import { ChevronRight } from '@lucide/vue';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '../shadcn/collapsible';
import { Button } from '../shadcn/button';

withDefaults(defineProps<{
  title?: string;
  open?: boolean;
  defaultOpen?: boolean;
  disabled?: boolean;
  triggerClass?: HTMLAttributes['class'];
  iconPosition?: 'start' | 'end';
}>(), { open: undefined });
const emit = defineEmits<{ 'update:open': [value: boolean] }>();
</script>

<template>
  <Collapsible :open="open" :default-open="defaultOpen" :disabled="disabled" class="ui-collapsible-section" @update:open="emit('update:open', $event)">
    <div v-if="$slots.operations" class="ui-collapsible-header">
      <CollapsibleTrigger as-child>
      <Button variant="ghost" type="button" class="ui-collapsible-trigger" :class="triggerClass">
        <ChevronRight v-if="iconPosition !== 'end'" class="ui-collapsible-chevron" :size="18" :stroke-width="2.5" aria-hidden="true" />
        <slot name="trigger"><span>{{ title }}</span></slot>
        <ChevronRight v-if="iconPosition === 'end'" class="ui-collapsible-chevron ui-collapsible-chevron-end" :size="18" :stroke-width="2.5" aria-hidden="true" />
      </Button>
      </CollapsibleTrigger>
      <div class="ui-collapsible-operations" @click.stop><slot name="operations" /></div>
    </div>
    <template v-else>
    <CollapsibleTrigger as-child>
      <Button variant="ghost" type="button" class="ui-collapsible-trigger" :class="triggerClass">
        <ChevronRight v-if="iconPosition !== 'end'" class="ui-collapsible-chevron" :size="18" :stroke-width="2.5" aria-hidden="true" />
        <slot name="trigger"><span>{{ title }}</span></slot>
        <ChevronRight v-if="iconPosition === 'end'" class="ui-collapsible-chevron ui-collapsible-chevron-end" :size="18" :stroke-width="2.5" aria-hidden="true" />
      </Button>
    </CollapsibleTrigger>
    </template>
    <slot name="preview" />
    <CollapsibleContent><div class="ui-collapsible-body"><slot /></div></CollapsibleContent>
  </Collapsible>
</template>

<style scoped>
.ui-collapsible-section {
  --disclosure-border: var(--kh-color-border, var(--as-border, var(--border)));
  --disclosure-primary: var(--kh-color-primary, var(--as-primary, var(--primary)));
  --disclosure-muted: var(--kh-color-surface-sunken, var(--as-bg-layout, var(--muted)));
  --disclosure-tint: var(--kh-color-primary-soft, color-mix(in srgb, var(--disclosure-primary) 10%, transparent));
  min-width: 0; flex-shrink: 0; border: 1px solid var(--disclosure-border); border-radius: 8px; overflow: hidden;
  transition: border-color 180ms ease;
}
.ui-collapsible-section[data-state="open"] { border-color: color-mix(in srgb, var(--disclosure-primary) 35%, var(--disclosure-border)); }
.ui-collapsible-header { display: flex; align-items: center; min-width: 0; background: var(--disclosure-muted); }
.ui-collapsible-header .ui-collapsible-trigger { flex: 1; width: auto; }
.ui-collapsible-operations { display: flex; align-items: center; gap: 6px; flex-shrink: 0; padding-right: 12px; }
.ui-collapsible-section[data-state="open"] > .ui-collapsible-header { background: var(--disclosure-tint); }
.ui-collapsible-trigger {
  display: flex; width: 100%; height: auto; min-width: 0; justify-content: flex-start; gap: 8px; padding: 10px 12px;
  border: 0; border-radius: 0; background: var(--disclosure-muted);
  color: var(--kh-color-text-secondary, var(--as-text-secondary, var(--muted-foreground)));
  font-size: 12px; line-height: 1.5; text-align: left; white-space: normal;
  transition: background-color 180ms ease, color 180ms ease;
}
.ui-collapsible-trigger:hover { background: var(--kh-color-surface-hover, var(--accent)); color: var(--kh-color-text-primary, var(--foreground)); }
.ui-collapsible-trigger[data-state="open"] { background: var(--disclosure-tint); color: var(--kh-color-text-primary, var(--foreground)); }
.ui-collapsible-trigger:focus-visible { outline: 2px solid var(--disclosure-primary); outline-offset: -2px; }
.ui-collapsible-chevron { width: 18px; height: 18px; flex-shrink: 0; color: var(--disclosure-primary); transition: transform 240ms ease; }
.ui-collapsible-chevron-end { margin-left: auto; }
.ui-collapsible-trigger[data-state="open"] > .ui-collapsible-chevron { transform: rotate(90deg); }
.ui-collapsible-body { min-width: 0; padding: 16px 12px; border-top: 1px solid var(--disclosure-border); }
.ui-collapsible-body :slotted(pre) { max-width: 100%; overflow: auto; }
.ui-collapsible-body :slotted(.ui-collapsible-section + .ui-collapsible-section) { margin-top: 10px; }
@media (prefers-reduced-motion: reduce) {
  .ui-collapsible-section, .ui-collapsible-trigger, .ui-collapsible-chevron { transition: none; }
}
</style>
