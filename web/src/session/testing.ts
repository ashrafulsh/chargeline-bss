import type { Person } from './person'

export const NADIA: Person = {
  id: 'nadia',
  name: 'Nadia Brandt',
  tenant: { slug: 'larkfield', name: 'Larkfield Mobile', currency: 'EUR', zone: 'Europe/Berlin' },
  roles: ['agent'],
  permissions: ['dashboard.use'],
}

export const ADA: Person = { ...NADIA, id: 'ada', name: 'Ada Larkin', roles: ['tenant-admin'], permissions: ['dashboard.use', 'user.manage'] }

export const INES: Person = { ...NADIA, id: 'ines', name: 'Ines Holt', roles: ['auditor'], permissions: ['audit.read'] }

export const PAT: Person = { id: 'pat', name: 'Pat Quill', roles: ['platform-admin'], permissions: ['ops.deadletter'] }
