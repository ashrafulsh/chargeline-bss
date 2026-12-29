import { useEffect, type ReactNode } from 'react'
import { Navigate, Outlet, type LoaderFunctionArgs } from 'react-router'
import { request } from '../api/request'
import { Account, AppFrame, PageHeader, PublicFrame, StateView, UiSettingsOf, type Task } from '../ui'
import { ME } from './address'
import type { Permission } from './permissions'
import { usePerson, type Person } from './person'

const TASKS: (Task & { permission: Permission })[] = [
  { to: '/console/users', label: 'Staff logins', permission: 'user.manage' },
  { to: '/console/audit', label: 'Audit trail', permission: 'audit.read' },
  { to: '/console/customers', label: 'Customers', permission: 'customer.read' },
  { to: '/console/catalog', label: 'Catalog', permission: 'catalog.read' },
  { to: '/console/orders', label: 'Orders', permission: 'order.read' },
  { to: '/console/fallout', label: 'Stuck orders', permission: 'order.fallout.resolve' },
  { to: '/console/approvals', label: 'Approvals', permission: 'balance.adjust.approve' },
  { to: '/console/charging/unfunded', label: 'Unfunded usage', permission: 'usage.unfunded.read' },
  { to: '/console/charging/rerating', label: 'Re-rating', permission: 'usage.unfunded.read' },
  { to: '/console/mediation', label: 'Usage files', permission: 'mediation.operate' },
  { to: '/console/mediation/discards', label: 'Discard requests', permission: 'mediation.discard.approve' },
  { to: '/console/resources/numbers', label: 'Phone numbers', permission: 'order.create' },
  { to: '/console/resources/sims', label: 'SIM cards', permission: 'order.create' },
  { to: '/console/settings/templates', label: 'Message texts', permission: 'template.manage' },
  { to: '/console/ops/dead-letters', label: 'Dead letters', permission: 'ops.deadletter' },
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

function useTasks() {
  const { permissions } = usePerson()
  return TASKS.filter(({ permission }) => permissions.includes(permission))
}

export function Home() {
  const [first] = useTasks()
  if (first) return <Navigate to={first.to} replace />
  return (
    <>
      <PageHeader title="Nothing here for you yet" />
      <p>No page of this version belongs to your role. The pages for it come with a later one.</p>
    </>
  )
}

export function StaffShell() {
  const { name, tenant } = usePerson()
  return (
    <AppFrame tasks={useTasks()} operator={tenant?.name} account={<Account name={name} onSignOut={signOut} />}>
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
