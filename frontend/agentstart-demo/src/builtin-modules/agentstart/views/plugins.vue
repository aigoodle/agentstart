<script setup lang="ts">
import { PluginManagerApp } from 'vue-agent-start/plugin-hub'
import { PageSurface, useShell } from '@shell'
const { user } = useShell()
</script>

<template>
  <PageSurface>
    <PluginManagerApp :tenant-id="user.tenantId" title="插件市场" />
  </PageSurface>
</template>
