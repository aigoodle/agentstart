<script setup lang="ts">
import { UiButton } from 'vue-agent-start/shell'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { AgentChatPage } from 'vue-agent-start/agent-studio'

const route = useRoute()
const router = useRouter()

const agentId = computed(() => String(route.params.id ?? ''))
</script>

<template>
  <div class="chat-view">
    <div class="chat-topbar">
      <UiButton variant="ghost" type="button" class="chat-back" @click="router.push({ name: 'AgentApps' })">
        ‹ 返回应用列表
      </UiButton>
      <span class="chat-sep">/</span>
      <span class="hud-label">对话调试</span>
      <span class="hud-mono chat-agent">{{ agentId }}</span>
    </div>
    <div class="chat-host">
      <AgentChatPage :agent-id="agentId" />
    </div>
  </div>
</template>

<style scoped>
.chat-topbar { display: flex; align-items: center; gap: 10px; font-size: 13px; color: var(--muted-foreground); }
.chat-back { font-size: 13px; background: var(--card); border: 1px solid var(--border); }
.chat-topbar .hud-label { color: inherit; }
.chat-agent { font-size: 12px; color: var(--as-highlight); min-width: 0; overflow: hidden; text-overflow: ellipsis; }
.chat-host :deep(.agent-start-chat-page) { padding: 18px 0 0; }
</style>
