<script setup lang="ts">
import { AgentAppsPage } from 'vue-agent-start/agent-studio'
import { PageSurface } from '@shell'
</script>

<template>
  <PageSurface>
    <AgentAppsPage :key="String($route.query.mode)" :initial-mode="$route.query.mode === 'workflow' ? 'workflow' : undefined" />
  </PageSurface>
</template>
