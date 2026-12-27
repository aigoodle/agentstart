<script setup lang="ts">
import { onErrorCaptured, ref, shallowRef, type Component } from 'vue'
import type { ViewLoader } from '../registry'

const props = defineProps<{ load: ViewLoader }>()
const widget = shallowRef<Component>()
const failed = ref(false)
function fail(error: unknown) {
  console.error('无法显示模块摘要', error)
  failed.value = true
  return false
}
onErrorCaptured(fail)
async function load() {
  widget.value = undefined
  failed.value = false
  try { widget.value = (await props.load()).default }
  catch (error) { fail(error) }
}
void load()
</script>

<template>
  <div v-if="failed" role="status">摘要暂不可用 <button type="button" @click="load">重试</button></div>
  <component v-else-if="widget" :is="widget" />
  <div v-else role="status">加载中…</div>
</template>

<style scoped>
[role=status] { color: var(--muted-foreground); }
button { border: 0; background: transparent; color: var(--as-highlight); cursor: pointer; font: inherit; }
</style>
