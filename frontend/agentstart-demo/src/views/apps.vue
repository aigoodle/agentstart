<script setup lang="ts">
import { AgentAppsPage } from 'vue-agent-start'
import DemoPageSurface from '../components/DemoPageSurface.vue'
</script>

<template>
  <DemoPageSurface>
    <AgentAppsPage :key="String($route.query.mode)" :initial-mode="$route.query.mode === 'workflow' ? 'workflow' : undefined" />
  </DemoPageSurface>
</template>
