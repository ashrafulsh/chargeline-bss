import { useId, useState } from 'react'
import { useListBalanceEntries, type BalanceEntry, type BalanceEntryPage, type Balances as Found } from '../generated/charging'
import { usePerson } from '../session/person'
import { asFailure, DataTable, LinkButton, StateView, useAddress, When, type Column } from '../ui'
import { Caps } from './Caps'
import { BalanceBar, useAmounts } from './BalanceBar'
import { ChangeBalance } from './ChangeBalance'
import { useBalances } from './useBalances'
import { ENTRIES, inOrder, titleOf } from './words'

const signed = (text: string, amount: string) => (Number(amount) > 0 ? `+${text}` : text)

function Entries({ balances }: { balances: Found }) {
  const id = useId()
  const text = useAmounts(balances.currency)
  const after = useAddress().params.get('after')
  const { data, ...answer } = useListBalanceEntries<BalanceEntryPage, Error>(balances.accountId, after === null ? {} : { after })
  const change = (name: 'granted' | 'used' | 'reserved', title: string): Column<BalanceEntry> => ({
    name,
    title,
    type: 'text',
    width: 130,
    value: (entry) => (Number(entry[name]) === 0 ? null : signed(text(entry[name], entry.unit), entry[name])),
  })
  const columns: Column<BalanceEntry>[] = [
    { name: 'at', title: 'When', type: 'time', value: ({ at }) => at },
    { name: 'balance', title: 'Balance', type: 'text', width: 140, value: ({ bucketKind, unit }) => titleOf({ kind: bucketKind, unit }) },
    { name: 'kind', title: 'What happened', type: 'text', value: ({ kind }) => ENTRIES[kind] },
    change('granted', 'Given'),
    change('used', 'Used'),
    change('reserved', 'Kept'),
    { name: 'source', title: 'Comes from', type: 'id', optional: true, value: ({ refId }) => refId },
  ]
  return (
    <section aria-labelledby={id} className="cl-movements">
      <h2 id={id}>Every movement</h2>
      <DataTable
        name="balance-entries"
        label="Every movement"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={(entry) => String(entry.id)}
        next={data?.next}
        otherLists={['tab', 'account']}
        empty={{ title: 'Nothing has moved yet' }}
      />
    </section>
  )
}

export function Balances({ account: { id, number } }: { account: { id: string; number: string } }) {
  const { permissions } = usePerson()
  const [asked, setAsked] = useState(false)
  const { data, error, refetch } = useBalances(id, { live: true })
  if (!data) {
    return error ? (
      <StateView kind="error" title="The balances could not be loaded" failure={asFailure(error)} onRetry={refetch} />
    ) : (
      <StateView kind="loading" label="Loading the balances" />
    )
  }
  const mayAsk = permissions.includes('balance.adjust.request')
  return (
    <>
      <p>
        This period ends <When at={data.periodEnd} />.
      </p>
      <p role="status" className={asked ? 'cl-good' : 'cl-unseen'}>
        {asked ? 'The change waits for the approval of another person.' : ''}
      </p>
      {data.buckets.length > 0 ? (
        <div className="cl-balances">
          {inOrder(data.buckets).map((bucket) => (
            <BalanceBar key={bucket.id} bucket={bucket} currency={data.currency} />
          ))}
        </div>
      ) : (
        <StateView kind="empty" title="No balance yet">
          <p>Allowances appear when the first line of the account works.</p>
        </StateView>
      )}
      <div className="cl-form-end">
        {mayAsk ? (
          <ChangeBalance
            balances={data}
            number={number}
            onAsked={() => {
              setAsked(true)
            }}
          />
        ) : null}
        {permissions.includes('usage.read') ? <LinkButton to={`/console/accounts/${id}/sessions`}>See what was used</LinkButton> : null}
      </div>
      <Caps account={id} />
      <Entries balances={data} />
    </>
  )
}
