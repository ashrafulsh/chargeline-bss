import { MenuOutlined } from '@ant-design/icons'
import { Button, Drawer } from 'antd'
import { useState, type ReactNode } from 'react'
import { NavLink } from 'react-router'

export interface Task {
  to: string
  label: string
  end?: boolean
}

interface AppFrameProps {
  tasks: Task[]
  operator?: string | undefined
  search?: ReactNode
  account?: ReactNode
  children: ReactNode
}

function Tasks({ tasks, onChoose }: { tasks: Task[]; onChoose?: () => void }) {
  return (
    <nav aria-label="Main">
      <ul className="cl-tasks">
        {tasks.map(({ to, label, end = false }) => (
          <li key={to}>
            <NavLink to={to} end={end} onClick={onChoose}>
              {label}
            </NavLink>
          </li>
        ))}
      </ul>
    </nav>
  )
}

function Mark() {
  return (
    <svg className="cl-mark" viewBox="0 0 28 12" aria-hidden="true">
      <rect className="cl-mark-1" width="14" height="12" />
      <rect className="cl-mark-2" x="15" width="8" height="12" />
      <rect className="cl-mark-3" x="24" width="4" height="12" />
    </svg>
  )
}

function Brand() {
  return (
    <span className="cl-brand">
      <Mark />
      <span className="cl-brand-word">Chargeline</span>
    </span>
  )
}

export function PublicFrame({ account, children }: { account?: ReactNode; children: ReactNode }) {
  return (
    <div className="cl-frame cl-frame-public">
      <header className="cl-head">
        <Brand />
        {account}
      </header>
      <main className="cl-sheet">
        <div>{children}</div>
      </main>
    </div>
  )
}

export function AppFrame({ tasks, operator, search, account, children }: AppFrameProps) {
  const [open, setOpen] = useState(false)
  const close = () => {
    setOpen(false)
  }
  return (
    <div className="cl-frame">
      <a className="cl-skip" href="#content">
        Skip to the content
      </a>
      <header className="cl-head">
        <Button
          className="cl-menu-button"
          type="text"
          icon={<MenuOutlined aria-hidden />}
          aria-label="Open the menu"
          onClick={() => {
            setOpen(true)
          }}
        />
        <Brand />
        <span className="cl-operator" title={operator}>
          {operator}
        </span>
        <div className="cl-head-search">{search}</div>
        {account}
      </header>
      <div className="cl-side">
        <Tasks tasks={tasks} />
      </div>
      <Drawer title="Menu" placement="left" size={260} open={open} onClose={close}>
        <Tasks tasks={tasks} onChoose={close} />
      </Drawer>
      <main id="content" className="cl-sheet" tabIndex={-1}>
        {children}
      </main>
    </div>
  )
}
