import { effectScope, ref, watch, type Ref } from 'vue'

type Store = Pick<Storage, 'getItem' | 'setItem'>

/** A workspace owns the refs and watchers, so a widget and its page share one value until logout. */
export function createModuleStorage(product: string, tenant: string, user: string, storage: () => Store = () => localStorage) {
  const scope = effectScope()
  const cache = new Map<string, Ref>()
  const temporary = ref(false)
  function use<T>(moduleId: string, key: string, seed: () => T, validate: (value: unknown) => value is T): Ref<T> {
    const name = 'agentstart.module:' + JSON.stringify([product, tenant, user, moduleId, key])
    const existing = cache.get(name)
    if (existing) return existing
    function read() {
      let raw: string | null = null
      try { raw = storage().getItem(name) }
      catch { temporary.value = true }
      if (raw !== null) {
        try {
          const value: unknown = JSON.parse(raw)
          if (validate(value)) return value
        } catch { /* Ignore incompatible or damaged demo data. */ }
      }
      return seed()
    }
    const state = ref(read()) as Ref<T>
    cache.set(name, state)
    scope.run(() => watch(state, value => {
      try { storage().setItem(name, JSON.stringify(value)) }
      catch { temporary.value = true }
    }, { deep: true }))
    return state
  }
  return { use, temporary }
}
