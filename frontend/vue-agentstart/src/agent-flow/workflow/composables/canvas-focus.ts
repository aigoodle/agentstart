import { ref } from 'vue';

/** The last canvas receiving a pointer owns shortcuts, including inline iteration canvases. */
export const activeWorkflowCanvas = ref<string>();
