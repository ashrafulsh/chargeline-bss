import type { Person } from './person'

export const NADIA: Person = {
  id: 'nadia',
  username: 'nadia.agent',
  name: 'Nadia Brandt',
  tenant: { slug: 'larkfield', name: 'Larkfield Mobile', currency: 'EUR', zone: 'Europe/Berlin' },
  roles: ['agent'],
  permissions: ['dashboard.use'],
}

export const ADA: Person = { ...NADIA, id: 'ada', username: 'ada.staff', name: 'Ada Larkin', roles: ['tenant-admin'], permissions: ['dashboard.use', 'user.manage'] }

export const INES: Person = { ...NADIA, id: 'ines', username: 'ines.staff', name: 'Ines Holt', roles: ['auditor'], permissions: ['audit.read'] }

export const PAT: Person = { id: 'pat', username: 'pat.staff', name: 'Pat Quill', roles: ['platform-admin'], permissions: ['ops.deadletter'] }

export const LENA: Person = {
  ...NADIA,
  id: 'lena',
  username: 'lena.staff',
  name: 'Lena Voss',
  roles: ['catalog-manager'],
  permissions: ['dashboard.use', 'catalog.read', 'catalog.write', 'catalog.publish'],
}

export const AMIR: Person = { ...NADIA, id: 'amir', username: 'amir.staff', name: 'Amir Sand', permissions: ['dashboard.use', 'customer.read', 'customer.write'] }

export const OTTO: Person = {
  ...AMIR,
  id: 'otto',
  username: 'otto.supervisor',
  name: 'Otto Reeve',
  roles: ['agent-supervisor'],
  permissions: [...AMIR.permissions, 'customer.reveal-sensitive', 'customer.erase'],
}
