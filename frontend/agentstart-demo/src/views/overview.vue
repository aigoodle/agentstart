<script setup lang="ts">
import {
  ApiOutlined, AppstoreOutlined, AreaChartOutlined, ClockCircleOutlined, CloudServerOutlined,
  DashboardOutlined, DatabaseOutlined, DeploymentUnitOutlined, ExperimentOutlined, FundOutlined,
  NodeIndexOutlined, ReloadOutlined, RightOutlined, RobotOutlined, ThunderboltOutlined,
  ToolOutlined, WalletOutlined, WarningOutlined,
} from '@ant-design/icons-vue'
import { Alert, Button, Card, Tag, UiCard } from 'vue-agent-start'
import { computed, onMounted, ref } from 'vue'
import { useTheme } from '../composables/useTheme'

const { isDark } = useTheme()
const isMock = __USE_MOCK__
const loading = ref(false)

interface LlmTotal {
  calls: number
  errors: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
  costMicros: number
  avgLatencyMs: number
}
interface TrendBucket {
  bucketStart: string
  calls: number
  errors: number
  totalTokens: number
  costMicros: number
  avgLatencyMs: number
}
interface RecentCall {
  id: string
  provider: string
  model: string
  promptTokens: number
  completionTokens: number
  totalTokens: number
  costMicros: number
  latencyMs: number
  success: boolean
  createdAt: string
}

const ENTITY_SOURCES = [
  { icon: AppstoreOutlined, label: '智能体应用', path: '/agents', route: '/apps' },
  { icon: DatabaseOutlined, label: '知识库', path: '/datasets', route: '/knowledge' },
  { icon: CloudServerOutlined, label: '模型', path: '/models', route: '/model' },
  { icon: NodeIndexOutlined, label: '工作流', path: '/workflows', route: '/apps?mode=workflow' },
  { icon: ThunderboltOutlined, label: '触发器', path: '/triggers', route: '/triggers' },
  { icon: ApiOutlined, label: 'MCP 服务', path: '/mcp-servers', route: '/mcp' },
  { icon: ExperimentOutlined, label: '技能', path: '/skills', route: '/skills' },
  { icon: ToolOutlined, label: '工具', path: '/tools', route: '/tools' },
  { icon: DeploymentUnitOutlined, label: '渠道定义', path: '/channels', route: '/channels' },
  { icon: RobotOutlined, label: '机器人连接', path: '/channel-connections', route: '/robots' },
]

const total = ref<LlmTotal | null>(null)
const trend = ref<TrendBucket[]>([])
const recent = ref<RecentCall[]>([])
const counts = ref<(number | null)[]>([])
const loadedAt = ref('')
const loadError = ref('')

async function api<T>(path: string): Promise<T> {
  const res = await fetch(`/api/agent-start${path}`)
  const json = (await res.json()) as { code: string; message?: string; data: T }
  if (json.code !== 'ok') throw new Error(json.message ?? json.code)
  return json.data
}

async function refresh() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const [t, tr, rc, ...entityLists] = await Promise.all([
      api<LlmTotal>('/llmops/total'),
      api<TrendBucket[]>('/llmops/trend?range=DAY'),
      api<RecentCall[]>('/llmops/recent?limit=8'),
      ...ENTITY_SOURCES.map((s) => api<unknown[]>(s.path).catch(() => null)),
    ])
    total.value = t
    trend.value = Array.isArray(tr) ? tr : []
    recent.value = Array.isArray(rc) ? rc : []
    counts.value = entityLists.map(list => Array.isArray(list) ? list.length : null)
    loadedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : String(e)
  } finally {
    loading.value = false
  }
}
onMounted(refresh)

const maxCalls = computed(() => Math.max(4, Math.ceil(Math.max(0, ...trend.value.map(b => b.calls)) / 4) * 4))
const errorRate = computed(() => {
  const t = total.value
  if (!t || t.calls === 0) return '0.00'
  return ((t.errors / t.calls) * 100).toFixed(2)
})

function fmtTokens(n: number): string {
  if (n >= 1e8) return `${(n / 1e8).toFixed(2)} 亿`
  if (n >= 1e4) return `${(n / 1e4).toFixed(1)} 万`
  return String(n)
}
function fmtCost(micros: number): string {
  return `¥${(micros / 1e6).toFixed(2)}`
}
function fmtMs(n: number): string {
  return n >= 1000 ? `${(n / 1000).toFixed(2)} s` : `${Math.round(n)} ms`
}
function fmtInt(n: number): string {
  return n.toLocaleString('zh-CN')
}
function hourOf(bucketStart: string): string {
  const d = new Date(bucketStart)
  return Number.isNaN(d.getTime()) ? '' : `${String(d.getHours()).padStart(2, '0')}:00`
}
function timeOf(createdAt: string): string {
  const d = new Date(createdAt)
  return Number.isNaN(d.getTime()) ? createdAt : d.toLocaleTimeString('zh-CN', { hour12: false })
}
function barTip(b: TrendBucket): string {
  return `${hourOf(b.bucketStart)} · 调用 ${fmtInt(b.calls)} · 错误 ${b.errors} · ${fmtTokens(b.totalTokens)} tokens · ${fmtMs(b.avgLatencyMs)}`
}
const metrics = computed(() => {
  const t = total.value
  return [
    { name: '总调用次数', value: t && fmtInt(t.calls), hint: '全部模型请求', icon: AreaChartOutlined, tone: 'var(--as-highlight)' },
    { name: '错误次数', value: t && fmtInt(t.errors), hint: t && `错误率 ${errorRate.value}%`, icon: WarningOutlined, tone: 'var(--destructive)' },
    { name: 'Token 消耗', value: t && fmtTokens(t.totalTokens), hint: t && `提示 ${fmtTokens(t.promptTokens)} · 补全 ${fmtTokens(t.completionTokens)}`, icon: FundOutlined, tone: '#9571ed' },
    { name: '平均延迟', value: t && fmtMs(t.avgLatencyMs), hint: '模型请求平均耗时', icon: ClockCircleOutlined, tone: '#d98a27' },
    { name: '累计成本', value: t && fmtCost(t.costMicros), hint: '按供应商定价折算', icon: WalletOutlined, tone: '#0aaf8e' },
  ]
})
</script>

<template>
  <div class="ov as-management" :aria-busy="loading">
    <header class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo"><DashboardOutlined /></div>
        <div class="as-page-header-text">
          <h1 class="as-page-title">总览驾驶舱</h1>
          <div class="as-page-subtitle">模型调用、资源用量与运行状态</div>
        </div>
      </div>
      <div class="as-page-header-controls">
        <Button :loading="loading" @click="refresh"><ReloadOutlined v-if="!loading" />刷新数据</Button>
      </div>
    </header>
    <Alert v-if="loadError" class="as-management-error" show-icon type="error" :message="'数据加载失败，' + loadError" />
    <section class="ov-grid ov-kpis" aria-label="模型用量">
      <UiCard v-for="m in metrics" :key="m.name" class="ov-kpi">
        <div>{{ m.name }}<span :style="{ '--tone': m.tone }"><component :is="m.icon" /></span></div>
        <strong>{{ m.value ?? '—' }}</strong>
        <small>{{ m.hint ?? '—' }}</small>
      </UiCard>
    </section>

    <section class="ov-grid ov-main">
      <Card title="模型调用趋势" class="ov-trend">
        <template #extra><Tag>近 24 小时</Tag></template>
        <div class="ov-legend"><span><i />调用次数</span><span><i />错误次数</span></div>
        <div v-if="trend.length" class="ov-chart">
          <div v-for="i in [0, 1, 2, 3, 4]" :key="i" class="ov-axis" :style="{ bottom: i * 25 + '%' }">
            <span>{{ fmtInt(maxCalls * i / 4) }}</span>
          </div>
          <div v-for="(b, i) in trend" :key="b.bucketStart" class="ov-column"
            :aria-label="barTip(b)" tabindex="0" role="img">
            <div class="ov-bar" :style="{ height: b.calls / maxCalls * 100 + '%' }">
              <div v-if="b.errors" :style="{ height: Math.min(100, b.errors / Math.max(1, b.calls) * 100) + '%' }" />
            </div>
            <small v-if="i % 4 === 0" class="ov-time">{{ hourOf(b.bucketStart) }}</small>
            <div class="ov-tip" aria-hidden="true" :class="{ 'ov-tip-end': i >= trend.length / 2 }">
              <b>{{ hourOf(b.bucketStart) }}</b>
              <span>调用 {{ fmtInt(b.calls) }} · 错误 {{ fmtInt(b.errors) }}</span>
              <span>{{ fmtTokens(b.totalTokens) }} tokens · {{ fmtMs(b.avgLatencyMs) }}</span>
            </div>
          </div>
        </div>
        <div v-else class="ov-empty">{{ loading ? '正在加载趋势…' : '暂无趋势数据' }}</div>
      </Card>
      <Card title="系统状态">
        <template #extra>
          <Tag :color="loadError ? 'red' : loading ? 'blue' : 'green'">{{ loadError ? '异常' : loading ? '更新中' : '连接正常' }}</Tag>
        </template>
        <dl>
          <div><dt>数据源</dt><dd>{{ isMock ? '模拟数据' : '后端代理' }}</dd></div>
          <div><dt>API 前缀</dt><dd>/api/agent-start</dd></div>
          <div><dt>组件库</dt><dd>vue-agent-start</dd></div>
          <div><dt>当前主题</dt><dd>{{ isDark ? '暗黑' : '明亮' }}</dd></div>
          <div><dt>更新时间</dt><dd>{{ loadedAt || '—' }}</dd></div>
        </dl>
      </Card>
    </section>

    <section aria-label="资源入口">
      <h2>资源入口</h2>
      <div class="ov-grid ov-links">
        <RouterLink v-for="(c, i) in ENTITY_SOURCES" :key="c.path" :to="c.route">
          <UiCard class="ov-link">
            <span class="ov-link-icon"><component :is="c.icon" aria-hidden="true" /></span>
            <div><span>{{ c.label }}</span><strong>{{ counts[i] ?? '—' }}</strong></div>
            <RightOutlined aria-hidden="true" />
          </UiCard>
        </RouterLink>
      </div>
    </section>
    <Card title="最近模型调用" class="ov-recent">
      <template #extra><span class="ov-caption">最近 {{ recent.length }} 条</span></template>
      <div class="ov-scroll">
        <table>
          <thead><tr><th>时间</th><th>供应商</th><th>模型</th><th>Tokens</th><th>延迟</th><th>成本</th><th>状态</th></tr></thead>
          <tbody>
            <tr v-for="r in recent" :key="r.id">
              <td>{{ timeOf(r.createdAt) }}</td><td>{{ r.provider }}</td><td>{{ r.model }}</td>
              <td>{{ fmtInt(r.totalTokens) }}</td><td>{{ fmtMs(r.latencyMs) }}</td><td>{{ fmtCost(r.costMicros) }}</td>
              <td><Tag :color="r.success ? 'green' : 'red'">{{ r.success ? '正常' : '失败' }}</Tag></td>
            </tr>
            <tr v-if="!recent.length"><td class="ov-empty" colspan="7">{{ loading ? '正在加载…' : '暂无调用记录' }}</td></tr>
          </tbody>
        </table>
      </div>
    </Card>
  </div>
</template>

<style scoped>
.ov { container: overview / inline-size; font-variant-numeric: tabular-nums; }
.ov-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: var(--as-catalog-gap); }
.ov-main { grid-template-columns: minmax(0, 2.2fr) minmax(285px, 1fr); margin-block: var(--as-catalog-gap) 24px; }
.ov-kpi { padding: 14px var(--as-card-space) 16px; gap: 5px; }
.ov-kpi > div, dl > div { display: flex; justify-content: space-between; align-items: center; color: var(--muted-foreground); font-size: 13px; }
.ov-kpi > div > span, .ov-link-icon {
  display: grid; place-items: center; flex: none; width: 30px; height: 30px; font-size: 16px;
  color: color-mix(in srgb, var(--tone) 80%, var(--foreground));
  background: color-mix(in srgb, var(--tone) 12%, var(--card)); border-radius: var(--as-field-radius);
}
.ov-kpi strong { font-weight: 650; font-size: clamp(21px, 2.1cqi, 30px); line-height: 1.3; overflow-wrap: anywhere; }
small, .ov-caption, .ov-legend { color: var(--muted-foreground); font-size: 12px; }
.ov-legend, .ov-legend span { display: flex; align-items: center; gap: 7px; }
.ov-legend { gap: 18px; }
.ov-legend i { width: 9px; height: 9px; border-radius: 3px; background: var(--as-highlight); }
.ov-legend span + span i, .ov-bar > div { background: var(--destructive); }
.ov-chart { position: relative; display: flex; height: 146px; margin: 22px 4px 26px 38px; }
.ov-axis { position: absolute; left: 0; right: 0; border-top: 1px dashed var(--border); pointer-events: none; }
.ov-axis span { position: absolute; top: 0; right: calc(100% + 9px); transform: translateY(-50%); font-size: 11px; color: var(--muted-foreground); }
.ov-column { position: relative; flex: 1; display: flex; align-items: flex-end; justify-content: center; min-width: 0; }
.ov-column:is(:hover, :focus-visible) { background: var(--as-selection-bg); outline: 1px solid var(--as-highlight); }
.ov-bar { width: 60%; max-width: 26px; background: var(--as-highlight); border-radius: 4px 4px 0 0; display: flex; align-items: flex-end; }
[data-visual='tech'] .ov-bar { background: linear-gradient(var(--as-highlight), var(--primary)); }
.ov-bar > div { width: 100%; min-height: 2px; }
.ov-time { position: absolute; top: calc(100% + 8px); font-size: 11px; }
.ov-tip {
  display: none; position: absolute; top: 4px; left: 100%; z-index: 2; width: max-content; gap: 4px;
  padding: 10px 12px; color: var(--foreground); background: var(--popover); font-size: 12px;
  border: 1px solid var(--border); border-radius: var(--as-field-radius); box-shadow: 0 4px 14px rgb(0 0 0 / 12%); pointer-events: none;
}
.ov-tip-end { right: 100%; left: auto; }
.ov-column:is(:hover, :focus-visible) .ov-tip { display: grid; }
dl, dd { margin: 0; }
dl > div { min-height: 42px; gap: 8px; }
dl > div + div { border-top: 1px solid var(--card-divider); }
dd { color: var(--foreground); overflow-wrap: anywhere; }
h2 { font-size: 16px; font-weight: 600; margin: 0 0 14px; }
.ov-links a { text-decoration: none; color: inherit; border-radius: var(--as-card-radius); }
.ov-link { flex-direction: row; align-items: center; gap: 12px; padding: 16px; height: 100%; transition: border-color .16s, box-shadow .16s; }
.ov-link-icon { --tone: var(--as-highlight); width: 36px; height: 36px; font-size: 18px; }
.ov-link > div { display: grid; gap: 4px; font-size: 13px; color: var(--muted-foreground); }
.ov-link strong { font-size: 19px; font-weight: 600; color: var(--foreground); }
.ov-link > .anticon { font-size: 11px; color: var(--muted-foreground); margin-left: auto; }
.ov-links a:is(:hover,:focus-visible) .ov-link { border-color: var(--as-highlight); box-shadow: var(--as-card-shadow-hover); }
.ov-links a:focus-visible { outline: 2px solid var(--as-highlight); outline-offset: 2px; }
.ov-recent { margin-top: 24px; }
.ov-scroll { overflow: auto; }
table { width: 100%; border-collapse: collapse; white-space: nowrap; font-size: 13px; text-align: start; }
td, th { padding: 12px; text-align: left; }
th { background: var(--secondary); color: var(--muted-foreground); font-weight: 500; }
tr + tr { border-top: 1px solid var(--border); }
tr:hover { background: var(--accent); }
:is(td, th):nth-child(n+4):nth-child(-n+6) { text-align: right; }
.ov-empty { color: var(--muted-foreground); text-align: center; padding-block: 48px; }
@container overview (max-width: 975px) {
  .ov-grid:not(.ov-main) { grid-template-columns: repeat(auto-fit, minmax(166px, 1fr)); }
}
@container overview (max-width: 780px) {
  .ov-main { grid-template-columns: minmax(0, 1fr); }
}
@container overview (max-width: 550px) {
  .ov-grid:not(.ov-main) { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .ov-kpi, .ov-link { padding: 12px; gap: 6px; }
  .ov-kpi:last-child { grid-column: 1/-1; }
  .ov-kpi small { text-wrap: balance; }
  .ov-link > .anticon { display: none; }
  .ov-link-icon { width: 30px; height: 30px; font-size: 15px; }
  .ov-time { font-size: 10px; }
  .ov-chart { margin-left: 28px; }
  .ov-tip { max-width: 125px; }
}
</style>
