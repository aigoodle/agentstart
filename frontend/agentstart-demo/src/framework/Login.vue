<script setup lang="ts">
import { ref } from 'vue'
import { ArrowRightOutlined } from '@ant-design/icons-vue'
import type { Product } from './context'

const props = defineProps<{ product: Product; login: (username: string, password: string) => Promise<void> }>()
const username = ref('')
const password = ref('')
const pending = ref(false)
const error = ref('')
const mock = __USE_MOCK__

async function submit() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try { await props.login(username.value.trim(), password.value) }
  catch (e) { error.value = e instanceof Error ? e.message : '登录失败，请重试' }
  finally { pending.value = false }
}
</script>

<template>
  <main class="sign-in">
    <div class="identity">
      <img v-if="product.logo" :src="product.logo" alt="" width="34" />
      <svg v-else viewBox="0 0 40 40" width="36" aria-hidden="true">
        <path fill="currentColor" d="m20 1 18 10v7L20 8 2 18v-7Zm-18 21 18-10 18 10v7L20 19 2 29Zm5 9 13-7 13 7-13 8Z"/>
      </svg>
      {{ product.name }}
    </div>
    <svg class="weave" viewBox="0 0 720 660" aria-hidden="true">
      <g fill="none" stroke="currentColor">
        <path v-for="n in 46" :key="n" :opacity=".16 + n / 72"
          :d="'M -30 ' + (n*6+320) + ' C 260 ' + (n*9-250) + ' 320 ' + (980-n*12) + ' 730 ' + (n*4+130)" />
      </g>
    </svg>
    <form @submit.prevent="submit">
      <h1>登录工作台</h1>
      <label>账号<input v-model="username" autocomplete="username" placeholder="请输入账号" required /></label>
      <label>密码<input v-model="password" type="password" autocomplete="current-password" placeholder="请输入密码" required /></label>
      <p v-if="error" role="alert">{{ error }}</p>
      <button :disabled="pending">{{ pending ? '正在登录…' : '登录' }} <ArrowRightOutlined aria-hidden="true" /></button>
      <small v-if="mock">本地模拟环境 · admin / 123456</small>
    </form>
  </main>
</template>

<style scoped>
.sign-in { height: 100%; display: grid; grid-template-columns: 1.15fr 1fr; position: relative; align-items: center; background: var(--background); color: var(--foreground); font: 15px var(--as-font-family); overflow: auto; }
.identity { position: absolute; display: flex; align-items: center; gap: 12px; top: 6%; left: 5%; font-size: 24px; font-weight: 650; }
.identity svg, .weave { color: var(--as-highlight); }
.weave { width: 100%; background: radial-gradient(ellipse at 40% 50%, color-mix(in srgb, currentColor 10%, transparent), transparent 68%); }
form { width: min(350px, 84%); justify-self: center; display: grid; gap: 24px; padding-block: 110px 48px; }
h1 { margin: 0 0 12px; font-size: 30px; letter-spacing: .04em; }
label { display: grid; gap: 9px; font-weight: 500; }
input, button { height: 46px; border-radius: var(--radius); font: inherit; }
input { background: var(--card); border: 1px solid var(--border); padding: 0 14px; min-width: 0; color: inherit; }
input:focus-visible, button:focus-visible { outline: 2px solid var(--ring); outline-offset: 3px; }
button { border: 0; font-weight: 600; display: flex; align-items: center; justify-content: center; gap: 10px; background: var(--primary); color: var(--primary-foreground); cursor: pointer; }
button:disabled { opacity: .65; }
small { color: var(--muted-foreground); text-align: center; }
p { color: var(--destructive); margin: 0; }
@media(max-width: 760px) { .sign-in { grid-template-columns: 1fr; } .weave { display: none; } .identity { top: 32px; left: 8%; } }
</style>
