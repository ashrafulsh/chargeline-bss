import { createContext, use } from 'react'

export interface UiSettings {
  locale: string
  zone: string
  user: string
}

export const UiContext = createContext<UiSettings>({ locale: 'en-GB', zone: 'UTC', user: 'nobody' })

export function useSettings() {
  return use(UiContext)
}
