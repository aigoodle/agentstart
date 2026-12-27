import { ref, watch } from 'vue'
import { readPreference, savePreference } from './appearanceStorage'

const key = 'agent-start-motion'

function initial() {
  const stored = readPreference(key)
  if (stored === 'on' || stored === 'off') return stored === 'on'
  return !window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

const motion = ref(initial())
function apply(enabled: boolean) {
  document.documentElement.dataset.shellMotion = enabled ? 'on' : 'off'
}
apply(motion.value)
watch(motion, enabled => {
  apply(enabled)
  savePreference(key, enabled ? 'on' : 'off')
})

export function useMotion() {
  return motion
}
