import {
  useListUnfundedUsage,
  type ListUnfundedUsageParams,
  type UnfundedEntry,
  type UnfundedPage as Page,
  type UnfundedReason,
} from '../generated/charging'
import { usePerson } from '../session/person'
import { DataTable, FilterBar, PageHeader, useAddress, useFormats, type Column, type Filter } from '../ui'
import { groupName, measureOfGroup, UNFUNDED_REASONS } from './words'

const FILTERS: Filter[] = [
  { type: 'date', name: 'from', label: 'First day' },
  { type: 'date', name: 'to', label: 'Last day' },
  { type: 'choice', name: 'reason', label: 'Reason', options: Object.entries(UNFUNDED_REASONS).map(([value, label]) => ({ value, label })) },
]

export function UnfundedPage() {
  const { params } = useAddress()
  const { permissions } = usePerson()
  const { about, price } = useFormats()
  const given = (name: string) => params.get(name) ?? undefined
  const from = given('from')
  const to = given('to')
  const reason = given('reason') as UnfundedReason | undefined
  const after = given('after')
  const wanted: ListUnfundedUsageParams = { ...(from ? { from } : {}), ...(to ? { to } : {}), ...(reason ? { reason } : {}), ...(after ? { after } : {}) }
  const { data, ...answer } = useListUnfundedUsage<Page, Error>(wanted)
  const columns: Column<UnfundedEntry>[] = [
    { name: 'at', title: 'Used', type: 'time', value: ({ at }) => at },
    { name: 'reason', title: 'Why nobody pays', type: 'text', value: ({ reason }) => UNFUNDED_REASONS[reason] },
    { name: 'service', title: 'Service', type: 'text', width: 150, value: ({ ratingGroup }) => groupName(ratingGroup) },
    { name: 'units', title: 'Amount', type: 'text', width: 120, value: ({ units, ratingGroup }) => about(Number(units), measureOfGroup(ratingGroup)) },
    {
      name: 'value',
      title: 'List value',
      type: 'text',
      width: 140,
      value: ({ listValue, currency }) => (listValue === undefined ? 'No price' : price(listValue, currency)),
    },
    {
      name: 'account',
      title: 'Account',
      type: 'text',
      width: 140,
      value: ({ accountId }) => (accountId === undefined ? 'No line found' : 'See the balances'),
      to: ({ accountId, customerId }) =>
        accountId && customerId && permissions.includes('customer.read') ? `/console/customers/${customerId}?tab=balances&account=${accountId}` : undefined,
    },
  ]
  return (
    <>
      <PageHeader title="Unfunded usage">
        <p className="cl-under-title">The network reported it and nobody pays for it. The list value is without tax.</p>
      </PageHeader>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="unfunded-usage"
        label="Unfunded usage"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'All usage is paid for', next: <p>Usage appears here when a wallet is empty, a cap is reached, or no price or line is found.</p> }}
      />
    </>
  )
}
