import { computed, reactive, watch } from 'vue'
import { readPreference, savePreference } from './appearanceStorage'

export type VisualMode = 'normal' | 'tech'

const STORAGE_KEY = 'agent-start-visual-mode'

function readInitial(): VisualMode {
  return readPreference(STORAGE_KEY) === 'normal' ? 'normal' : 'tech'
}

const state = reactive<{ value: VisualMode }>({ value: readInitial() })

function apply(mode: VisualMode) {
  document.documentElement.dataset.visual = mode
}

if (typeof document !== 'undefined') apply(state.value)

watch(
  () => state.value,
  (value) => {
    apply(value)
    savePreference(STORAGE_KEY, value)
  },
)

export function useVisualMode() {
  const isTech = computed(() => state.value === 'tech')
  function toggle() {
    state.value = state.value === 'tech' ? 'normal' : 'tech'
  }
  function set(mode: VisualMode) {
    state.value = mode
  }
  return { mode: computed(() => state.value), isTech, toggle, set }
}
