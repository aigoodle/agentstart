<script setup lang="ts">
import { ref } from 'vue';
import { FileArchive, Play, Upload } from '@lucide/vue';
import type { SkillEntity, SkillOutput, SkillReview, SkillsNamespace } from '../client';
import { Button, Modal, Tag, Textarea, message } from '../ui';
import { confirmAction } from '../ui/components/modalService';

const props = defineProps<{ skills: SkillsNamespace }>();
const emit = defineEmits<{ changed: [] }>();
const open = ref(false);
const busy = ref(false);
const uploading = ref(false);
const skill = ref<SkillEntity>();
const review = ref<SkillReview>();
const file = ref<File>();
const stdin = ref('');
const output = ref<SkillOutput>();
const error = ref('');

async function submit(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await action();
  } catch (reason) {
    error.value = reason instanceof Error ? reason.message : '操作失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

async function inspect(target: SkillEntity) {
  skill.value = target;
  review.value = undefined;
  uploading.value = false;
  stdin.value = '';
  output.value = undefined;
  const detail = await props.skills.review(target.id);
  // 清单和源码必须来自同一版本，避免误审已被其他人替换的脚本。
  if (detail.version !== target.version) {
    emit('changed');
    throw new Error('版本已变化，请关闭后重新打开。');
  }
  review.value = detail;
}

function show(target?: SkillEntity) {
  skill.value = target;
  review.value = undefined;
  file.value = undefined;
  error.value = '';
  open.value = true;
  uploading.value = !target;
  if (target) void submit(() => inspect(target));
}

function pick(event: Event) {
  const chosen = (event.target as HTMLInputElement).files?.[0];
  error.value = '';
  file.value = undefined;
  if (!chosen) return;
  if (!/\.(zip|rar|tgz|gz)$/i.test(chosen.name) || !chosen.size || chosen.size > 1024 * 1024) {
    error.value = '请选择非空的 ZIP、RAR、TGZ 或 GZ 文件，不超过 1 MiB。';
    return;
  }
  file.value = chosen;
}

async function upload() {
  const selected = file.value;
  if (!selected) return;
  if (
    skill.value &&
    !(await confirmAction('替换会覆盖原内容并退回草稿，重新发布前不可用。确定继续？'))
  )
    return;
  await submit(async () => {
    const draft = await props.skills.upload(selected, skill.value);
    emit('changed');
    message.success('已导入草稿，请核对指令和源码');
    await inspect(draft);
  });
}

async function changeStatus(status: 'DISABLED' | 'PUBLISHED') {
  const current = skill.value;
  if (!current || !review.value) return;
  if (
    status === 'PUBLISHED' &&
    !(await confirmAction('已核对技能指令及全部源码，确认发布此版本？'))
  )
    return;
  await submit(async () => {
    const next = await props.skills.setStatus(current.id, status, current.version);
    emit('changed');
    await inspect(next);
  });
}

function run() {
  const current = skill.value;
  const detail = review.value;
  if (!current || !detail?.script || !detail.sandboxAvailable || current.status !== 'PUBLISHED')
    return;
  output.value = undefined;
  void submit(async () => {
    output.value = await props.skills.execute(current.id, detail.version, stdin.value);
  });
}

defineExpose({ show });
</script>

<template>
  <Modal
    v-model:open="open"
    :width="700"
    :closable="!busy"
    :mask-closable="!busy"
    :keyboard="!busy"
    :title="uploading ? (skill ? '替换技能包' : '上传技能包') : skill?.name"
  >
    <div class="package" :aria-busy="busy">
      <template v-if="uploading">
        <label class="picker">
          <FileArchive :size="28" />
          <strong>{{ file?.name || '点击选择技能包，或拖到这里' }}</strong>
          <span>ZIP、RAR4、TAR.GZ、TGZ、单文件 GZ · 最多 1 MiB</span>
          <input
            type="file"
            aria-label="选择技能包"
            accept=".zip,.rar,.tgz,.gz"
            :disabled="busy"
            @change="pick"
          />
        </label>
        <p>
          只允许 SKILL.md 和可选的
          scripts/main.py，可放在同一个顶层目录。上传后仅保存草稿，不运行代码。
        </p>
        <details>
          <summary>查看 SKILL.md 示例</summary>
          <pre>
---
name: report
description: 核对报表中的异常值
---
逐行检查数据并列出异常项。</pre>
          <p>中文名称需另填英文 code。简介为单行文本，最多 1024 字符。</p>
        </details>
      </template>
      <template v-else-if="skill">
        <div class="identity">
          <Tag>v{{ skill.version }}</Tag
          >{{ skill.code }} ·
          {{
            skill.status === 'PUBLISHED' ? '已发布' : skill.status === 'DRAFT' ? '草稿' : '已停用'
          }}
        </div>
        <p>{{ skill.description }}</p>
        <details open>
          <summary>SKILL.md · 只读指令</summary>
          <pre>{{ skill.instructions }}</pre>
        </details>
        <details v-if="review?.script" open>
          <summary>scripts/main.py · Python</summary>
          <pre>{{ review.script }}</pre>
        </details>
        <small>SHA-256 · {{ skill.packageHash }}</small>
        <template v-if="review?.script">
          <p v-if="!review.sandboxAvailable">未配置沙箱，无法执行。请联系管理员。</p>
          <p v-else-if="skill.status !== 'PUBLISHED'">审核并发布后可在隔离沙箱中运行。</p>
          <template v-else>
            <Textarea
              v-model:value="stdin"
              :rows="3"
              aria-label="标准输入"
              placeholder="标准输入（最多 8 KiB），请勿填写密钥"
            />
            <Button :loading="busy" @click="run"><Play :size="14" />沙箱运行</Button>
            <div v-if="output" role="status">
              <strong>{{ output.success ? '执行成功' : '执行失败' }}</strong>
              <pre>{{ output.stdout || '无标准输出' }}</pre>
              <pre v-if="output.stderr" class="error">{{ output.stderr }}</pre>
            </div>
          </template>
        </template>
      </template>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
    </div>
    <template #footer>
      <Button :disabled="busy" @click="open = false">关闭</Button>
      <Button v-if="uploading" type="primary" :disabled="!file" :loading="busy" @click="upload">
        <Upload :size="15" />导入草稿
      </Button>
      <template v-else-if="review">
        <Button
          :disabled="busy"
          @click="
            file = undefined;
            uploading = true;
            error = '';
          "
          >替换技能包</Button
        >
        <Button
          v-if="skill?.status === 'PUBLISHED'"
          danger
          :disabled="busy"
          @click="changeStatus('DISABLED')"
          >停用</Button
        >
        <Button v-else type="primary" :disabled="busy" @click="changeStatus('PUBLISHED')"
          >审核并发布</Button
        >
      </template>
    </template>
  </Modal>
</template>

<style scoped>
.package {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.picker {
  position: relative;
  display: grid;
  justify-items: center;
  gap: 6px;
  padding: 30px 12px;
  text-align: center;
  border: 1px dashed var(--as-mgmt-line, currentColor);
  border-radius: 10px;
}
.picker:focus-within,
.picker:hover {
  outline: 2px solid currentColor;
}
.picker input {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  opacity: 0;
  cursor: pointer;
}
.identity {
  display: flex;
  align-items: center;
  gap: 10px;
}
small,
.picker span {
  font-size: 12px;
  opacity: 0.78;
}
summary {
  cursor: pointer;
  font-weight: 600;
}
pre {
  margin: 8px 0 0;
  padding: 12px;
  background: color-mix(in srgb, currentColor 5%, transparent);
  border-radius: 6px;
  white-space: pre-wrap;
  max-height: 30vh;
  overflow: auto;
  font:
    13px/1.6 ui-monospace,
    monospace;
}
.error {
  color: var(--as-danger, #c33d38);
}
</style>
