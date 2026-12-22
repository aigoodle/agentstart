<script setup lang="ts">
import { AppstoreOutlined, BlockOutlined, CheckOutlined, DatabaseOutlined, PlusOutlined, SettingOutlined } from '@ant-design/icons-vue'
import { ref } from 'vue'
import {
  UiButton, Card, Tag, Segmented,
  UiInput, UiTextarea, UiLabel, UiNativeSelect, UiCheckbox, UiSwitch, UiSlider,
  UiTabs, UiTabsList, UiTabsTrigger, UiTabsContent, UiBadge, UiSeparator,
  Modal, Drawer, Button, InputNumber, Select, JsonSchemaForm,
} from 'vue-agent-start'
import DemoPageSurface from '../components/DemoPageSurface.vue'

const view = ref('网格')
const name = ref('AgentStart')
const description = ref('为应用配置默认的模型供应商和推理参数。')
const provider = ref(1)
const tags = ref<string[]>(['LLM'])
const enabled = ref(true)
const checked = ref(false)
const temperature = ref([0.7])
const count = ref(3)
const modalOpen = ref(false)
const drawerOpen = ref(false)
const nestedOpen = ref(false)
const saved = ref('')
const schemaValue = ref({ retries: 3, enabled: true, strategy: 'DIRECT' })
const providers = [{ value: 1, label: 'OpenAI' }, { value: 2, label: '阿里云百炼' }, { value: 3, label: '暂未接入', disabled: true }]
const schema = { type: 'object', properties: {
  retries: { type: 'integer', title: '重试次数', minimum: 0 },
  enabled: { type: 'boolean', title: '启用' },
  strategy: { type: 'string', title: '查询策略', enum: ['DIRECT', 'MULTI_QUERY'] },
} }
function save() { saved.value = `已保存 ${name.value} · ${providers.find(item => item.value === provider.value)?.label}`; modalOpen.value = false }
</script>

<template>
  <DemoPageSurface>
    <div class="as-management ui-demo">
      <header class="as-page-header">
        <div class="as-page-header-main">
          <div class="as-page-logo"><BlockOutlined /></div>
          <div class="as-page-header-text">
            <h1 class="as-page-title">UI 组件</h1>
            <div class="as-page-subtitle">切换顶栏的风格和明暗主题，预览组件的交互状态。</div>
          </div>
        </div>
      </header>
      <UiTabs default-value="form">
        <UiTabsList aria-label="组件分类">
          <UiTabsTrigger value="form">表单组件</UiTabsTrigger>
          <UiTabsTrigger value="catalog">卡片与标签</UiTabsTrigger>
          <UiTabsTrigger value="overlay">弹窗与抽屉</UiTabsTrigger>
        </UiTabsList>
        <UiTabsContent value="form">
          <div class="ui-demo-grid">
            <Card title="输入与选择">
              <div class="ui-demo-fields">
                <div><UiLabel for="ui-name">名称</UiLabel><UiInput id="ui-name" v-model="name" placeholder="输入名称" /></div>
                <div><UiLabel for="ui-description">说明</UiLabel><UiTextarea id="ui-description" v-model="description" /></div>
                <div><UiLabel for="ui-provider">模型供应商</UiLabel><UiNativeSelect id="ui-provider" v-model="provider" :options="providers" placeholder="选择供应商" /></div>
                <div><UiLabel for="ui-tags">能力标签</UiLabel><Select id="ui-tags" v-model:value="tags" mode="tags" :options="[{value:'LLM',label:'LLM'},{value:'Embedding',label:'Embedding'}]" allow-clear /></div>
                <div><UiLabel for="ui-count">重试次数</UiLabel><InputNumber id="ui-count" v-model:value="count" :min="0" :max="10" /></div>
                <UiSeparator />
                <div class="ui-demo-inline">
                  <UiSwitch id="ui-enabled" v-model="enabled" /><UiLabel for="ui-enabled">启用服务</UiLabel>
                  <UiCheckbox id="ui-confirm" v-model="checked" /><UiLabel for="ui-confirm">确认设置</UiLabel>
                </div>
                <div><UiLabel>Temperature · {{ temperature[0] }}</UiLabel><UiSlider v-model="temperature" aria-label="Temperature" :min="0" :max="2" :step="0.1" /></div>
              </div>
              <template #meta><UiBadge variant="secondary">供应商编号 {{ provider }}</UiBadge></template>
            </Card>
            <div class="ui-demo-stack">
              <Card title="按钮与切换">
                <div class="ui-demo-fields">
                  <div class="ui-demo-inline"><UiButton @click="modalOpen = true"><PlusOutlined />主要操作</UiButton><UiButton variant="outline" @click="drawerOpen = true">次要操作</UiButton><UiButton variant="destructive" @click="tags = []">清空标签</UiButton></div>
                  <div class="ui-demo-inline"><UiButton variant="ghost" @click="tags = ['LLM']">恢复标签</UiButton><UiButton disabled>不可用</UiButton><Button loading>加载中</Button></div>
                  <div><UiLabel>视图</UiLabel><Segmented v-model:value="view" :options="['网格','列表','紧凑']" aria-label="视图" /></div>
                </div>
              </Card>
              <Card title="动态表单">
                <JsonSchemaForm v-model="schemaValue" :schema="schema" />
                <pre class="ui-demo-result">{{ JSON.stringify(schemaValue, null, 2) }}</pre>
              </Card>
            </div>
          </div>
        </UiTabsContent>
        <UiTabsContent value="catalog">
          <div class="as-management-grid">
            <Card variant="management" title="智能体应用" subtitle="Agent" description="查看应用设置，调整名称和模型供应商。" @click="modalOpen = true">
              <template #icon><AppstoreOutlined /></template>
              <template #badge><Tag color="green">已发布</Tag></template>
              <template #meta>应用工坊</template>
              <template #actions><Button size="small" @click.stop="modalOpen = true"><SettingOutlined />设置</Button></template>
            </Card>
            <Card variant="management" title="知识库" subtitle="文档与检索" description="查看和修改知识库说明。" @click="drawerOpen = true">
              <template #icon><DatabaseOutlined /></template>
              <template #badge><Tag color="orange">草稿</Tag></template>
              <template #meta>知识与模型</template>
              <template #actions><Button size="small" @click.stop="drawerOpen = true">详情</Button></template>
            </Card>
            <Card variant="create" title="新建应用" subtitle="预览创建弹窗" @click="modalOpen = true" />
          </div>
          <Card title="状态标签" class="ui-demo-badges">
            <div class="ui-demo-inline">
              <Tag>默认</Tag><Tag color="blue">运行中</Tag><Tag color="green"><CheckOutlined />已完成</Tag>
              <Tag color="orange">待配置</Tag><Tag color="red">失败</Tag><Tag color="purple">工作流</Tag>
            </div>
          </Card>
        </UiTabsContent>
        <UiTabsContent value="overlay">
          <Card title="弹窗与抽屉" description="可以在抽屉内打开第二层弹窗，按 Esc 逐层关闭。">
            <div class="ui-demo-inline"><UiButton @click="modalOpen = true">打开弹窗</UiButton><UiButton variant="outline" @click="drawerOpen = true">打开抽屉</UiButton></div>
          </Card>
        </UiTabsContent>
      </UiTabs>
      <p v-if="saved" role="status">{{ saved }}</p>
      <Modal v-model:open="modalOpen" title="编辑设置" @ok="save">
        <div class="ui-demo-fields">
          <div><UiLabel for="ui-modal-name">名称</UiLabel><UiInput id="ui-modal-name" v-model="name" /></div>
          <div><UiLabel for="ui-modal-provider">模型供应商</UiLabel><UiNativeSelect id="ui-modal-provider" v-model="provider" :options="providers" /></div>
        </div>
      </Modal>
      <Drawer v-model:open="drawerOpen" title="服务设置" :width="440">
        <div class="ui-demo-fields">
          <div><UiLabel for="ui-drawer-desc">说明</UiLabel><UiTextarea id="ui-drawer-desc" v-model="description" /></div>
          <UiButton @click="nestedOpen = true">在抽屉中打开弹窗</UiButton>
        </div>
        <Modal v-model:open="nestedOpen" title="嵌套弹窗" @ok="nestedOpen = false"><p>按 Esc 关闭后，焦点回到抽屉。</p></Modal>
      </Drawer>
    </div>
  </DemoPageSurface>
</template>
<style scoped>
.ui-demo :deep([data-slot='tabs-content']) { margin-top: 20px; }
.ui-demo-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(366px, 100%), 1fr)); gap: var(--as-catalog-gap); align-items: start; }
.ui-demo-stack, .ui-demo-fields { display: grid; min-width: 0; gap: var(--as-catalog-gap); }
.ui-demo-fields > div:not(.ui-demo-inline) { display: grid; gap: 6px; min-width: 0; justify-items: start; }
.ui-demo-fields :deep([data-slot='slider']) { margin-block: 8px; }
.ui-demo-inline { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.ui-demo-result { margin: 12px 0 0; padding: 14px; border-radius: var(--as-field-radius); background: var(--muted); color: var(--muted-foreground); font-size: 12px; line-height: 1.55; white-space: pre-wrap; overflow-wrap: anywhere; }
.ui-demo-badges { margin-top: var(--as-catalog-gap); }
</style>
