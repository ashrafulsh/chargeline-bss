import 'antd/dist/reset.css'
import './fonts.css'
import './ui.css'
import { App, ConfigProvider } from 'antd'
import { useState, type ReactNode } from 'react'
import { UiContext, useSettings, type UiSettings } from './settings'
import { antTheme, themeVariables } from './theme'

function browserSettings(): UiSettings {
  const { locale, timeZone } = Intl.DateTimeFormat().resolvedOptions()
  return { locale, zone: timeZone, user: 'nobody' }
}

export function UiSettingsOf({ children, ...given }: Partial<UiSettings> & { children: ReactNode }) {
  return <UiContext value={{ ...useSettings(), ...given }}>{children}</UiContext>
}

export function UiProvider({ children, ...given }: Partial<UiSettings> & { children: ReactNode }) {
  const [theme] = useState(() => antTheme(!matchMedia('(prefers-reduced-motion: reduce)').matches))
  return (
    <UiContext value={{ ...browserSettings(), ...given }}>
      <style href="chargeline-theme" precedence="theme">
        {themeVariables}
      </style>
      <ConfigProvider theme={theme} wave={{ disabled: true }}>
        <App>{children}</App>
      </ConfigProvider>
    </UiContext>
  )
}
