import { ref } from 'vue'

// The shell still applies appearance changes when the browser blocks local storage.
export const temporaryPreferences = ref(false)

export function readPreference(key: string) {
  try { return localStorage.getItem(key) }
  catch { temporaryPreferences.value = true; return null }
}

export function savePreference(key: string, value: string) {
  try { localStorage.setItem(key, value) }
  catch { temporaryPreferences.value = true }
}
