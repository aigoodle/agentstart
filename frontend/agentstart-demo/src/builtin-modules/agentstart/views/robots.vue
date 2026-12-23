<script setup lang="ts">
import type { RobotUser } from 'vue-agent-start/channel-hub'
import { MyRobotsPanel } from 'vue-agent-start/channel-hub'
import { PageSurface, useShell } from '@shell'

const { user } = useShell()
const robot: RobotUser = { userId: user.id, username: user.username, realName: user.realName }
</script>

<template>
  <PageSurface>
    <MyRobotsPanel :user="robot" :tenant-id="user.tenantId" />
  </PageSurface>
</template>
