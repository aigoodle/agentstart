<script setup lang="ts">
import { message } from '../../../ui/message';

defineProps<{ mainData?: any }>();
defineEmits<{ (e: 'formSubmit', v: any): void }>();

// 宿主尚未接入服务选择器时，仅在用户尝试导入时提示。
defineExpose({
  showModal: () => message.info('暂未接入服务选择器，请手动填写请求地址。'),
  hideModal: () => {},
});
</script>

<template>
  <slot />
</template>
