<script setup lang="ts">
import { ConnectorHubApp } from 'vue-agent-start/connector-hub'
import { PageSurface, useShell } from '@shell'
const { user } = useShell()
</script>

<template>
  <PageSurface>
    <ConnectorHubApp :tenant-id="user.tenantId" />
  </PageSurface>
</template>
