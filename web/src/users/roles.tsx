import type { StaffRole } from '../generated/commerce'
import { ChoiceList, FormField } from '../ui'

const ROLES: Record<StaffRole, { label: string; text: string }> = {
  agent: { label: 'Agent', text: 'Serves customers: orders, changes, payments and disputes.' },
  'agent-supervisor': { label: 'Agent supervisor', text: 'Does the work of an agent, approves balance changes and sees protected customer data.' },
  'order-operator': { label: 'Order operator', text: 'Repairs orders that are stuck, imports phone numbers and SIM cards.' },
  'catalog-manager': { label: 'Catalog manager', text: 'Writes and publishes offers and prices.' },
  'billing-operator': { label: 'Billing operator', text: 'Runs bills, settlements and reminders, corrects usage.' },
  'finance-controller': { label: 'Finance controller', text: 'Approves bill runs, refunds and write-offs, closes the books.' },
  'ra-analyst': { label: 'Revenue analyst', text: 'Finds usage that was never charged and follows it up.' },
  auditor: { label: 'Auditor', text: 'Reads the books and who changed what. Changes nothing.' },
  'tenant-admin': { label: 'Administrator', text: 'Manages staff logins, message templates and webhooks.' },
}

const CHOICES = Object.entries(ROLES).map(([value, role]) => ({ value, ...role }))

function checkRoles(value: unknown) {
  return Array.isArray(value) && value.length > 0 ? undefined : 'Give at least one role.'
}

export function RolesField() {
  return (
    <FormField name="roles" label="Roles" check={checkRoles}>
      <ChoiceList label="Roles" choices={CHOICES} />
    </FormField>
  )
}
