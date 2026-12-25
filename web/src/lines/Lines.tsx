import { useId } from 'react'
import { useListSubscriptions, type Account, type SubscriptionEntry, type SubscriptionPage } from '../generated/commerce'
import { usePerson } from '../session/person'
import { DataTable, LinkButton, useAddress, type Column } from '../ui'
import { STATES } from './words'

const COLUMNS: Column<SubscriptionEntry>[] = [
  {
    name: 'number',
    title: 'Number or access',
    type: 'text',
    width: 180,
    value: ({ number, accessRef }) => number ?? accessRef ?? 'No number',
    to: ({ id }) => `/console/subscriptions/${id}`,
  },
  { name: 'offer', title: 'Offer', type: 'text', value: ({ offer }) => offer },
  {
    name: 'state',
    title: 'State',
    type: 'state',
    width: 260,
    value: ({ state }) => state,
    states: STATES,
    note: ({ applying }) => (applying ? 'being applied' : undefined),
  },
]

export function Lines({ account }: { account: Account }) {
  const id = useId()
  const mayOrder = usePerson().permissions.includes('order.create') && account.state !== 'CLOSED'
  const after = useAddress().params.get('after')
  const { data, ...answer } = useListSubscriptions<SubscriptionPage, Error>({ accountId: account.id, ...(after === null ? {} : { after }) })
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>Lines</h2>
      {mayOrder ? <LinkButton to={`/console/orders/new?accountId=${account.id}`}>New order</LinkButton> : null}
      <DataTable
        name="lines"
        label="Lines"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={data?.next}
        otherLists={['tab', 'account']}
        empty={{ title: 'No line yet' }}
      />
    </section>
  )
}
