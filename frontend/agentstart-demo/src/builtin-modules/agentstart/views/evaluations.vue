<script setup lang="ts">
import { EvaluationHubApp } from 'vue-agent-start/evaluation-hub'
import { ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { PageSurface } from '@shell'

const hub = ref<InstanceType<typeof EvaluationHubApp>>()
onBeforeRouteLeave(() => !hub.value?.dirty || window.confirm('放弃评测集中未保存的修改并离开？'))
</script>

<template>
  <PageSurface>
    <EvaluationHubApp ref="hub" />
  </PageSurface>
</template>
