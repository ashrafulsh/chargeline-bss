import { WarningOutlined } from '@ant-design/icons'
import type { ReactNode } from 'react'

export function Fault({ children }: { children: ReactNode }) {
  return (
    <span className="cl-danger">
      <WarningOutlined aria-hidden /> {children}
    </span>
  )
}
