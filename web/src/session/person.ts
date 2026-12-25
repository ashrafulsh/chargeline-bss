import { useRouteLoaderData } from 'react-router'
import type { Operator } from '../generated/commerce'
import type { Permission } from './permissions'

export interface Person {
  id: string
  username: string
  name: string
  tenant?: Operator | null
  roles: string[]
  permissions: Permission[]
}

export const SIGNED_IN = 'signed-in'

export function usePerson() {
  return useRouteLoaderData(SIGNED_IN) as Person
}
