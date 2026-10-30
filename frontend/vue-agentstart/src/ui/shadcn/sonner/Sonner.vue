<script lang="ts" setup>
import type { ToasterProps } from "vue-sonner"
import { reactiveOmit, useMutationObserver, usePreferredDark } from "@vueuse/core"
import { computed, ref } from "vue"
import { cn } from "../utils"
import { CircleCheckIcon, InfoIcon, Loader2Icon, OctagonXIcon, TriangleAlertIcon, XIcon } from "@lucide/vue"
import { Toaster as Sonner } from "vue-sonner"

const props = withDefaults(defineProps<ToasterProps>(), {
  richColors: true,
})
const delegatedProps = reactiveOmit(props, "toastOptions", "theme", "style")
const preferredDark = usePreferredDark()
const root = typeof document === "undefined" ? undefined : document.documentElement
const documentTheme = ref<"light" | "dark">("light")
function syncTheme() {
  documentTheme.value = root?.dataset.theme === "dark" || root?.classList.contains("dark") ? "dark" : "light"
}
syncTheme()
useMutationObserver(root, syncTheme, { attributes: true, attributeFilter: ["class", "data-theme"] })
const theme = computed(() => props.theme === "system"
  ? (preferredDark.value ? "dark" : "light")
  : props.theme ?? documentTheme.value)
const style = computed(() => ({
  "--normal-bg": "var(--popover)",
  "--normal-text": "var(--popover-foreground)",
  "--normal-border": "var(--border)",
  "--normal-bg-hover": "var(--accent)",
  "--normal-border-hover": "var(--border)",
  ...props.style,
}))
// Close clicks must not start Sonner's swipe/pointer-capture gesture. In
// vue-sonner 2.x its BUTTON check misses SVG/path targets inside the button.
function onPointerDownCapture(event: PointerEvent) {
  if (event.target instanceof Element && event.target.closest("[data-close-button]")) {
    event.stopPropagation()
  }
}
const toastOptions = computed(() => ({
  ...props.toastOptions,
  classes: {
    ...props.toastOptions?.classes,
    toast: cn("group toast shadow-lg", props.toastOptions?.classes?.toast),
    description: cn(props.richColors ? "" : "!text-muted-foreground", props.toastOptions?.classes?.description),
    actionButton: cn("!bg-primary !text-primary-foreground", props.toastOptions?.classes?.actionButton),
    cancelButton: cn("!bg-muted !text-muted-foreground", props.toastOptions?.classes?.cancelButton),
    closeButton: cn("as-toast-close", props.toastOptions?.classes?.closeButton),
  },
}))
</script>

<template>
  <Sonner
    class="toaster group agent-start-toaster"
    :theme="theme"
    :style="style"
    :toast-options="toastOptions"
    v-bind="delegatedProps"
    @pointerdown.capture="onPointerDownCapture"
  >
    <template #success-icon>
      <CircleCheckIcon class="size-4" />
    </template>
    <template #info-icon>
      <InfoIcon class="size-4" />
    </template>
    <template #warning-icon>
      <TriangleAlertIcon class="size-4" />
    </template>
    <template #error-icon>
      <OctagonXIcon class="size-4" />
    </template>
    <template #loading-icon>
      <div>
        <Loader2Icon class="size-4 animate-spin" />
      </div>
    </template>
    <template #close-icon>
      <XIcon class="size-4" />
    </template>
  </Sonner>
</template>

<style>
/* Inherit the toast surface so close buttons follow both neutral and rich colors. */
.agent-start-toaster[data-sonner-toaster] [data-sonner-toast] .as-toast-close {
  background: inherit;
  color: inherit;
  border-color: inherit;
}
.agent-start-toaster[data-sonner-toaster] [data-sonner-toast] .as-toast-close:hover {
  background: var(--normal-bg-hover);
  color: var(--accent-foreground);
  border-color: var(--normal-border-hover);
}
.agent-start-toaster[data-sonner-toaster] [data-sonner-toast] .as-toast-close:focus-visible {
  outline: 2px solid var(--ring);
  outline-offset: 2px;
}
</style>
