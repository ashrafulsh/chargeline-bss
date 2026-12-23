import { useEffect, type ReactNode } from 'react'
import { Outlet, type LoaderFunctionArgs } from 'react-router'
import { request } from '../api/request'
import { Account, AppFrame, PublicFrame, StateView, UiSettingsOf, type Task } from '../ui'
import { ME } from './address'
import type { Permission } from './permissions'
import { usePerson, type Person } from './person'

const TASKS: (Task & { permission: Permission })[] = [
  { to: '/console', label: 'Service notices', permission: 'dashboard.use', end: true },
  { to: '/console/users', label: 'Staff logins', permission: 'user.manage' },
]

export function whoIsSignedIn({ request: { signal } }: LoaderFunctionArgs) {
  return request<Person>(ME, { signal })
}

async function signOut() {
  await request('/auth/logout', { method: 'POST' })
  location.replace('/login?reason=signed-out')
}

export function SignedIn() {
  const { id, tenant } = usePerson()
  useEffect(() => {
    const comeBack = () => {
      request<Person>(ME, {}).then(
        (person) => {
          if (person.id !== id) location.reload()
        },
        () => undefined,
      )
    }
    addEventListener('focus', comeBack)
    return () => {
      removeEventListener('focus', comeBack)
    }
  }, [id])
  return (
    <UiSettingsOf user={id} {...(tenant ? { zone: tenant.zone } : {})}>
      <Outlet />
    </UiSettingsOf>
  )
}

export function StaffShell() {
  const { name, tenant, permissions } = usePerson()
  return (
    <AppFrame
      tasks={TASKS.filter(({ permission }) => permissions.includes(permission))}
      operator={tenant?.name}
      account={<Account name={name} onSignOut={signOut} />}
    >
      <Outlet />
    </AppFrame>
  )
}

export function CareShell() {
  const { name } = usePerson()
  return (
    <PublicFrame account={<Account name={name} onSignOut={signOut} />}>
      <Outlet />
    </PublicFrame>
  )
}

export function OutsideTheShell({ children }: { children: ReactNode }) {
  return <PublicFrame account={<Account name="" onSignOut={signOut} />}>{children}</PublicFrame>
}

export function Needs({ permission }: { permission: Permission }) {
  return usePerson().permissions.includes(permission) ? <Outlet /> : <StateView kind="forbidden" permission={permission} />
}
