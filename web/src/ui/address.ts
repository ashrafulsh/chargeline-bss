import { useLocation, useSearchParams } from 'react-router'

const PLACE = 'after'

interface Change {
  keepPlace?: boolean
  replace?: boolean
  hidden?: Record<string, string>
}

export function useAddress() {
  const [params, setParams] = useSearchParams()
  const state = useLocation().state as { hidden?: Record<string, string> } | null
  const known = state?.hidden ?? {}
  return {
    params,
    hidden: known,
    change(next: Record<string, string | undefined>, { keepPlace = false, replace = false, hidden = known }: Change = {}) {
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
        { replace, state: { hidden } },
      )
    },
  }
}
