<script setup lang="ts">
import { EvaluationHubApp } from 'vue-agent-start'
import { ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import DemoPageSurface from '../components/DemoPageSurface.vue'

const hub = ref<InstanceType<typeof EvaluationHubApp>>()
onBeforeRouteLeave(() => !hub.value?.dirty || window.confirm('放弃评测集中未保存的修改并离开？'))
</script>

<template>
  <DemoPageSurface>
    <EvaluationHubApp ref="hub" />
  </DemoPageSurface>
</template>
