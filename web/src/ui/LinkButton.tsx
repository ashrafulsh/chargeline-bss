import { Button } from 'antd'
import type { ReactNode } from 'react'
import { useHref, useLinkClickHandler } from 'react-router'

export function LinkButton({ to, primary = false, children }: { to: string; primary?: boolean; children: ReactNode }) {
  return (
    <Button type={primary ? 'primary' : 'default'} href={useHref(to)} onClick={useLinkClickHandler(to)}>
      {children}
    </Button>
  )
}
