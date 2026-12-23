import { App, Button } from 'antd'
import { useState } from 'react'
import { asFailure } from './failure'

export function Account({ name, onSignOut }: { name: string; onSignOut: () => Promise<unknown> }) {
  const { message } = App.useApp()
  const [leaving, setLeaving] = useState(false)
  async function signOut() {
    setLeaving(true)
    try {
      await onSignOut()
    } catch (thrown) {
      void message.error(`You are still signed in. ${asFailure(thrown).message}`)
      setLeaving(false)
    }
  }
  return (
    <div className="cl-account">
      <span className="cl-account-name" title={name}>
        {name}
      </span>
      <Button type="text" loading={leaving} onClick={() => void signOut()}>
        Sign out
      </Button>
    </div>
  )
}
