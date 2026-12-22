<script setup lang="ts">
import { Form as AForm, FormItem as AFormItem, Input as AInput, Select as ASelect, SelectOption as ASelectOption } from '../../ui';

import { Card as AsShadcnCard } from '../../ui/shadcn/card';

import { Button as AsShadcnButton } from '../../ui/shadcn/button';

import { computed, defineComponent, h, ref } from 'vue';

import {
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
} from '@ant-design/icons-vue';
import { Modal } from '../../ui';
import OutputStructureToggle from './OutputStructureToggle.vue';

const props = defineProps({
  showTitle: {
    type: Boolean,
    default: () => true,
  },
  readonly: {
    type: Boolean,
    default: () => false,
  },
  forceStructured: {
    type: Boolean,
    default: () => false,
  },
  allowRootType: {
    type: Boolean,
    default: false,
  },
  parentHierarchy: {
    type: Array,
    default: () => [],
  },
  mainData: {
    type: Object,
    default: () => {},
  },
});

const visible = ref<boolean>(false);

const formState: any = defineModel();
const editItem: any = ref({});
const model: any = ref({});
const parentModel: any = ref({});

const structData = computed(() => formState.value?.structOutput?.data ?? []);
const structuredVisible = computed(() => formState.value?.structOutputEnabled || props.forceStructured);
const rootChildren = computed(() => structData.value[0]?.children ?? []);
const totalFields = computed(() => {
  let count = 0;
  const walk = (arr: any[]) => {
    arr?.forEach((n) => {
      count += 1;
      if (n.children) walk(n.children);
    });
  };
  walk(rootChildren.value);
  return count;
});

const toAddItem = (item: any) => {
  model.value = {
    id: (globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`),
    description: '',
    name: '',
    type: 'string',
  };
  editItem.value = null;
  parentModel.value = item;
  visible.value = true;
};
const toEditItem = (item: any) => {
  editItem.value = item;
  model.value = { ...item };
  visible.value = true;
};
const removeItem = (item: any) => {
  for (const root of structData.value) deleteNode(root, item);
};
const submitForm = () => {
  if (
    (model.value.type === 'array' || model.value.type === 'object') &&
    !model.value.children
  ) {
    model.value.children = [];
  }
  if (editItem.value) {
    Object.assign(editItem.value, model.value);
  } else {
    if (!parentModel.value.children) parentModel.value.children = [];
    parentModel.value.children.push({ ...model.value });
  }
  visible.value = false;
};

function deleteNode(tree: any, target: any) {
  if (tree.children && tree.children.length > 0) {
    const index = tree.children.findIndex((node: any) => node === target);
    if (index === -1) {
      for (const child of tree.children) {
        const deleted = deleteNode(child, target);
        if (deleted) return true;
      }
    } else {
      tree.children.splice(index, 1);
      return true;
    }
  }
  return false;
}

const closePanel = () => {
  visible.value = false;
};

const ROOT_TYPES = [{ value: 'object', label: 'object {}' }, { value: 'array', label: 'array []' }];
function changeRootType(root: any, type: string) {
  root.type = type;
  if (type === 'array') root.itemsType = 'object';
}
const hasFields = (root: any) => root.type !== 'array' || !root.itemsType || root.itemsType === 'object';

const typeLabel = (type: string) => {
  if (type === 'array') return 'array';
  return type || 'string';
};

const TreeNode: any = defineComponent({
  name: 'OutputTreeNode',
  props: {
    node: { type: Object, required: true },
    readonly: { type: Boolean, default: false },
    depth: { type: Number, default: 0 },
  },
  emits: ['edit', 'add', 'remove'],
  setup(props, { emit }) {
    return () => {
      const { node, readonly, depth } = props;
      const isBranch = node.type === 'object' || node.type === 'array';
      const typeClass = `wf-out-type-${node.type || 'string'}`;

      const rowChildren: any[] = [
        h('span', { class: 'wf-out-row-caret' }, isBranch ? '▾' : '·'),
        h('span', { class: 'wf-out-row-name' }, node.name || '未命名'),
        h(
          'span',
          { class: ['wf-out-type-pill', typeClass] },
          node.type === 'array' ? 'array' : node.type || 'string',
        ),
        node.description
          ? h('span', { class: 'wf-out-row-desc' }, node.description)
          : null,
      ];

      if (!readonly) {
        rowChildren.push(
          h('div', { class: 'wf-out-row-actions' }, [
            isBranch
              ? h(
                  AsShadcnButton,
                  {
                    class: 'wf-out-row-action-add',
                    variant: 'ghost',
                    size: 'sm',
                    title: '添加子字段',
                    onClick: (e: Event) => {
                      e.stopPropagation();
                      emit('add', node);
                    },
                  },
                  () => [h(PlusOutlined)],
                )
              : null,
            h(
              'a',
              {
                class: 'wf-out-row-action wf-out-row-action-edit',
                title: '编辑',
                onClick: (e: Event) => {
                  e.stopPropagation();
                  emit('edit', node);
                },
              },
              [h(EditOutlined)],
            ),
            h(
              'a',
              {
                class: 'wf-out-row-action wf-out-row-action-danger',
                title: '删除',
                onClick: (e: Event) => {
                  e.stopPropagation();
                  emit('remove', node);
                },
              },
              [h(DeleteOutlined)],
            ),
          ]),
        );
      }

      const row = h(
        'div',
        {
          class: 'wf-out-row',
          style: { paddingLeft: `${depth * 14}px` },
          onClick: () => !readonly && emit('edit', node),
        },
        rowChildren,
      );

      const children =
        isBranch && node.children && node.children.length > 0
          ? node.children.map((c: any) =>
              h(TreeNode, {
                key: c.id || c.name,
                node: c,
                readonly,
                depth: depth + 1,
                onEdit: (n: any) => emit('edit', n),
                onAdd: (n: any) => emit('add', n),
                onRemove: (n: any) => emit('remove', n),
              }),
            )
          : [];

      return h('div', { class: 'wf-out-node' }, [row, ...children]);
    };
  },
});
</script>

<template>
  <AsShadcnCard class="output-card">
    <div class="output-card-head" v-if="showTitle">
      <div class="output-card-head-left">
        <span class="output-card-title">输出变量</span>
        <span v-if="structuredVisible" class="output-card-count">
          {{ totalFields }} 字段
        </span>
      </div>
      <OutputStructureToggle
        v-if="!readonly"
        v-model="formState"
      />
    </div>

    <div class="output-card-body">
      <template v-if="structuredVisible">
        <div class="output-tree">
          <template v-for="root in structData" :key="root.id">
            <div class="output-tree-root">
              <div class="output-tree-root-title">
                <span class="output-tree-root-name">{{ root.name }}</span>
                <span v-if="!allowRootType || readonly" class="wf-out-type-pill" :class="`wf-out-type-${root.type}`">
                  {{ root.type === 'array' ? `array<${root.itemsType || 'object'}>` : typeLabel(root.type) }}
                </span>
                <span v-if="root.description && !allowRootType" class="output-tree-root-desc">
                  {{ root.description }}
                </span>
                <div v-if="allowRootType && !readonly" class="output-root-types">
                  <a-select :value="root.type" @update:value="changeRootType(root, $event)" :options="ROOT_TYPES" size="small"
                    aria-label="输出类型" class="output-root-type-select" />
                  <span v-if="root.type === 'array' && root.itemsType && root.itemsType !== 'object'" class="wf-out-type-pill">{{ root.itemsType }} 元素（已有配置）</span>
                </div>
                <AsShadcnButton variant="ghost" size="sm"
                  v-if="!readonly && hasFields(root)"
                  type="button"
                  class="output-tree-root-add"
                  :class="{ 'output-tree-root-add-after-type': allowRootType }"
                  @click="toAddItem(root)"
                >
                  <PlusOutlined />
                  <span>添加字段</span>
                </AsShadcnButton>
              </div>

              <p v-if="root.type === 'array'" class="output-root-hint">
                {{ hasFields(root) ? '每项是一个对象，下面定义对象字段；整个数组可用于迭代。' : `输出 ${root.itemsType} 数组，无需添加字段。` }}
              </p>
              <div
                v-if="hasFields(root) && (!root.children || root.children.length === 0)"
                class="output-empty"
              >
                <span>点击右侧「添加字段」定义输出结构</span>
              </div>

              <div v-else-if="hasFields(root)" class="output-tree-children">
                <TreeNode
                  v-for="child in root.children"
                  :key="child.id || child.name"
                  :node="child"
                  :readonly="readonly"
                  :depth="1"
                  @edit="toEditItem"
                  @add="toAddItem"
                  @remove="removeItem"
                />
              </div>
            </div>
          </template>
        </div>

        <Modal
          v-model:open="visible"
          :mask-closable="false"
          title="结构化字段定义"
          :ok-text="editItem ? '更新' : '添加'"
          cancel-text="取消"
          @ok="submitForm"
          @cancel="closePanel"
        >
          <div class="output-modal-body">
            <a-form
              :model="model"
              name="basic"
              :label-col="{ span: 5 }"
              :wrapper-col="{ span: 17 }"
              autocomplete="off"
              layout="horizontal"
            >
              <a-form-item label="名称" name="name">
                <a-input
                  v-model:value="model.name"
                  placeholder="字段名，如 category"
                />
              </a-form-item>
              <a-form-item label="描述" name="description">
                <a-input
                  v-model:value="model.description"
                  placeholder="用于指导 LLM 输出"
                />
              </a-form-item>
              <a-form-item label="类型" name="type">
                <a-select v-model:value="model.type" style="width: 100%">
                  <a-select-option value="string">String</a-select-option>
                  <a-select-option value="number">Number</a-select-option>
                  <a-select-option value="boolean">Boolean</a-select-option>
                  <a-select-option value="object">Object</a-select-option>
                  <a-select-option value="array">Array[Object]</a-select-option>
                </a-select>
              </a-form-item>
              <a-form-item label="示例" name="example">
                <a-input
                  v-model:value="model.example"
                  placeholder="可选，示例值"
                />
              </a-form-item>
            </a-form>
          </div>
        </Modal>
      </template>

      <div v-else class="output-plain">
        <div
          v-for="(item, idx) in formState.output"
          :key="`${item.name}-${idx}`"
          class="output-plain-row"
        >
          <div class="output-plain-name">{{ item.name }}</div>
          <span class="wf-out-type-pill" :class="`wf-out-type-${item.type}`">
            {{ typeLabel(item.type) }}
          </span>
          <div class="output-plain-label">{{ item.label }}</div>
        </div>
        <div
          v-if="!formState.output || formState.output.length === 0"
          class="output-empty"
        >
          <span>暂无输出定义</span>
        </div>
      </div>
    </div>
  </AsShadcnCard>
</template>

<style scoped>
.output-card {
  --wf-out-panel-bg: var(--as-bg-layout, #f3f7fd);
  --wf-out-surface: var(--as-bg, #fff);
  --wf-out-surface-soft: var(--as-bg-layout, #eaf2fc);
  --wf-out-surface-hover: color-mix(in srgb, var(--as-primary, #1677ff) 8%, var(--as-bg, #fff));
  --wf-out-border: var(--as-border, #b9cce5);
  --wf-out-border-soft: var(--as-border-secondary, #d2dfef);
  --wf-out-text: var(--as-text, #183153);
  --wf-out-text-secondary: var(--as-text-secondary, #58708f);
  --wf-out-text-muted: var(--as-text-secondary, #8296ae);
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 0;
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
}

.output-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.output-card-head-left {
  display: flex;
  align-items: center;
  gap: 6px;
}

.output-card-title {
  font-size: var(--wf-config-title-size, 14px);
  font-weight: 600;
  color: var(--wf-out-text);
}

.output-card-count {
  padding: 1px 6px;
  font-size: var(--wf-config-hint-size, 12px);
  font-weight: 500;
  color: var(--wf-out-text-secondary);
  background: var(--wf-out-surface-soft);
  border-radius: 999px;
}

/* -------- 结构化输出树 -------- */
.output-tree {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.output-tree-root {
  padding: 8px 10px;
  background: var(--wf-out-surface);
  border: 1px solid var(--wf-out-border-soft);
  border-radius: 8px;
}

.output-tree-root-title {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  padding-bottom: 6px;
  border-bottom: 1px dashed var(--wf-out-border);
  margin-bottom: 4px;
}

.output-tree-root-name {
  font-size: 12px;
  font-weight: 600;
  color: var(--wf-out-text);
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
}

.output-tree-root-desc {
  flex: 1;
  min-width: 0;
  font-size: var(--wf-config-hint-size, 12px);
  color: var(--wf-out-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.output-tree-children {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

/* 根节点右上角"添加字段"：文字按钮样式，走 vben 主题色 */
.output-tree-root-add {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  padding: 2px 8px;
  font-size: 11px;
  font-family: inherit;
  color: hsl(var(--primary));
  background: hsl(var(--primary) / 10%);
  border: 0;
  border-radius: 4px;
  cursor: pointer;
  transition: background 0.12s, color 0.12s;
}

.output-tree-root-add:hover {
  color: hsl(var(--primary));
  background: hsl(var(--primary) / 20%);
}

.output-root-types {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  flex: none;
}
.output-root-types :deep(.as-select-field) { flex: none; width: auto; }
.output-root-types :deep(.as-select-trigger) {
  height: 28px;
  padding: 0 8px;
  font-size: 11px;
  gap: 6px;
}
.output-root-types :deep(.output-root-type-select) { width: 96px; }
.output-tree-root-add-after-type { margin-left: 0; }

.output-root-hint {
  margin: 6px 0;
  color: var(--wf-out-text-secondary);
  font-size: 11px;
  line-height: 1.6;
}
/* -------- 空态 -------- */
.output-empty {
  padding: 10px;
  text-align: center;
  font-size: 11px;
  color: var(--wf-out-text-muted);
  background: var(--wf-out-surface);
  border: 1px dashed var(--wf-out-border);
  border-radius: 6px;
}

/* -------- 非结构化输出（简单列表） -------- */
.output-plain {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.output-plain-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  font-size: 12px;
  background: var(--wf-out-surface);
  border: 1px solid var(--wf-out-border-soft);
  border-radius: 6px;
}

.output-plain-name {
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
  color: var(--wf-out-text);
  font-weight: 500;
}

.output-plain-label {
  margin-left: auto;
  color: var(--wf-out-text-secondary);
  font-size: var(--wf-config-hint-size, 12px);
}

.output-modal-body {
  padding-top: 8px;
}
</style>

<!--
  以下样式作用于由 TreeNode（inline defineComponent + h()）渲染的元素。
  <style scoped> 编译出的属性选择器无法命中 h() 产物，因此必须写在非
  scoped 块里。类名统一加 wf-out- 前缀（库级命名空间），避免与宿主页面的
  .output-row 之类的通用类名冲突。
-->
<style>
.wf-out-node {
  display: flex;
  flex-direction: column;
}

.wf-out-row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 6px 5px 4px;
  font-size: 12px;
  border-radius: 6px;
  cursor: pointer;
  transition: background 0.12s, box-shadow 0.12s;
}

.wf-out-row:hover {
  background: var(--wf-out-surface-hover, #e2edfb);
  box-shadow: inset 0 0 0 1px var(--wf-out-border, #b9cce5);
}

.wf-out-row-caret {
  flex: none;
  width: 10px;
  font-size: 10px;
  color: var(--wf-out-text-muted, #8296ae);
  text-align: center;
}

.wf-out-row-name {
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
  color: var(--wf-out-text, #183153);
  font-weight: 500;
}

.wf-out-row-desc {
  flex: 1;
  min-width: 0;
  color: var(--wf-out-text-muted, #8296ae);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--wf-config-hint-size, 12px);
}

.wf-out-row-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  margin-left: auto;
  flex: none;
  opacity: 0.85;
  transition: opacity 0.15s;
}

.wf-out-row:hover .wf-out-row-actions {
  opacity: 1;
}

.wf-out-row-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  padding: 0;
  color: var(--wf-out-text-secondary, #58708f);
  border-radius: 4px;
  font-size: 13px;
  line-height: 1;
  transition: background 0.12s, color 0.12s, transform 0.12s;
}

.wf-out-row-action .anticon {
  font-size: 13px;
}

.wf-out-row-action:hover {
  transform: translateY(-1px);
}

/* 编辑：跟随 vben --primary 主题色（design-tokens/default.css 中 --primary: 212 100% 45%）；
 * 宿主未定义该 token 时退回默认蓝，避免 hsl() 收到空值导致声明失效。 */
.wf-out-row-action-edit {
  color: hsl(var(--primary, 212 100% 45%));
}

.wf-out-row-action-edit:hover {
  color: hsl(var(--primary, 212 100% 45%));
  background: hsl(var(--primary, 212 100% 45%) / 14%);
}

/* 新增：走当前节点主题色（--wf-accent 由 NodeConfigCard 注入） */
.wf-out-row-action-add {
  color: var(--wf-accent, #6366f1);
}

.wf-out-row-action-add:hover {
  background: color-mix(in srgb, var(--wf-accent, #6366f1) 14%, transparent);
}

/* 删除：红色，常态即可辨识 */
.wf-out-row-action-danger {
  color: #ef4444;
}

.wf-out-row-action-danger:hover {
  color: #dc2626;
  background: #fef2f2;
}

/* 类型徽章（在 h() 渲染的行内也会用到，因此和 action 一起放非 scoped） */
.wf-out-type-pill {
  flex: none;
  padding: 1px 6px;
  font-size: 10px;
  font-weight: 600;
  border-radius: 4px;
  line-height: 1.5;
  letter-spacing: 0.2px;
  text-transform: lowercase;
  border: 1px solid transparent;
}

.wf-out-type-string {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, var(--as-success, #10b981) 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, var(--as-success, #10b981) 40%, var(--as-border-secondary, #e5e7eb));
}

.wf-out-type-number {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, var(--as-warning, #f59e0b) 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, var(--as-warning, #f59e0b) 40%, var(--as-border-secondary, #e5e7eb));
}

.wf-out-type-boolean {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, #8b5cf6 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, #8b5cf6 40%, var(--as-border-secondary, #e5e7eb));
}

.wf-out-type-object {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, var(--as-primary, #1677ff) 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, var(--as-primary, #1677ff) 40%, var(--as-border-secondary, #e5e7eb));
}

.wf-out-type-array {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, #ec4899 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, #ec4899 40%, var(--as-border-secondary, #e5e7eb));
}

.wf-out-type-file {
  color: var(--as-text, #183153);
  background: color-mix(in srgb, var(--as-text-secondary, #64748b) 14%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, var(--as-text-secondary, #64748b) 40%, var(--as-border-secondary, #e5e7eb));
}

</style>
