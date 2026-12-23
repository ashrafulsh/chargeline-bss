import type { ReactNode } from 'react'

export function PageHeader({ title, action, children }: { title: string; action?: ReactNode; children?: ReactNode }) {
  return (
    <header className="cl-page-header">
      <div>
        <h1>{title}</h1>
        {children}
      </div>
      {action}
    </header>
  )
}
