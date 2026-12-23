import { useSearchParams } from 'react-router'

const PLACE = 'after'

export function useAddress() {
  const [params, setParams] = useSearchParams()
  return {
    params,
    change(next: Record<string, string | undefined>, { keepPlace = false, replace = false } = {}) {
      setParams(
        (before) => {
          const changed = new URLSearchParams(before)
          if (!keepPlace) changed.delete(PLACE)
          for (const [name, value] of Object.entries(next)) {
            if (value) changed.set(name, value)
            else changed.delete(name)
          }
          return changed
        },
        { replace },
      )
    },
  }
}
