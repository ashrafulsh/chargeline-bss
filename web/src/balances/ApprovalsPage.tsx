import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { onlyOnce } from '../api/request'
import {
  approveBalanceChange,
  getListBalanceChangesQueryKey,
  getListBalanceEntriesQueryKey,
  getReadBalancesQueryKey,
  rejectBalanceChange,
  useListBalanceChanges,
  BalanceChangeState,
  type BalanceChange,
  type BalanceChangePage,
  type ListBalanceChangesParams,
} from '../generated/charging'
import { usePerson } from '../session/person'
import { ConfirmAction, DataTable, FilterBar, Flex, LinkButton, PageHeader, useAddress, useFormats, type Column, type Filter } from '../ui'
import { CHANGE_STATES, REASONS, titleOf } from './words'

const EVERY_HALF_MINUTE = 30_000

const FILTERS: Filter[] = [
  {
    type: 'choice',
    name: 'state',
    label: 'State',
    options: Object.entries(CHANGE_STATES).map(([value, { word }]) => ({ value, label: word })),
    initial: BalanceChangeState.PENDING,
  },
]

function useWritten() {
  const { price, about } = useFormats()
  return ({ amount, unit, currency }: BalanceChange) =>
    `${Number(amount) > 0 ? '+' : ''}${unit === 'MONEY' ? price(amount, currency) : about(Number(amount), unit)}`
}

function Decide({ change, onDone }: { change: BalanceChange; onDone: (said: string) => void }) {
  const client = useQueryClient()
  const { username } = usePerson()
  const written = useWritten()
  const [keys] = useState({ approve: onlyOnce(), reject: onlyOnce() })
  const object = `${written(change)}, ${titleOf({ kind: change.bucketKind, unit: change.unit }).toLowerCase()}`

  const decide = (send: () => Promise<unknown>, said: string) => async () => {
    try {
      await send()
      onDone(said)
    } finally {
      for (const queryKey of [getListBalanceChangesQueryKey(), getReadBalancesQueryKey(change.accountId), getListBalanceEntriesQueryKey(change.accountId)]) {
        void client.invalidateQueries({ queryKey })
      }
    }
  }

  if (change.state !== 'PENDING') return null
  if (change.requestedBy === username) return <p>You asked for this change yourself. Another person has to decide.</p>
  return (
    <Flex wrap gap="small">
      <ConfirmAction
        safe
        action="Approve"
        object={object}
        keep="Not now"
        effect="The balance changes at once. The customer can use it right away."
        onConfirm={decide(() => approveBalanceChange(change.id, keys.approve), 'The change was approved.')}
      />
      <ConfirmAction
        action="Reject"
        object={object}
        keep="Not now"
        effect="The balance stays as it is. A new request is needed to change it."
        onConfirm={decide(() => rejectBalanceChange(change.id, keys.reject), 'The change was rejected.')}
      />
    </Flex>
  )
}

export function ApprovalsPage() {
  const { params, change: goTo } = useAddress()
  const written = useWritten()
  const [done, setDone] = useState('')
  const after = params.get('after')
  const wanted = { state: params.get('state') ?? BalanceChangeState.PENDING, ...(after ? { after } : {}) } as ListBalanceChangesParams
  const { data, ...answer } = useListBalanceChanges<BalanceChangePage, Error>(wanted, { query: { refetchInterval: EVERY_HALF_MINUTE } })
  const columns: Column<BalanceChange>[] = [
    { name: 'change', title: 'Change', type: 'text', width: 150, value: written },
    { name: 'balance', title: 'Balance', type: 'text', width: 120, value: ({ bucketKind, unit }) => titleOf({ kind: bucketKind, unit }) },
    { name: 'reason', title: 'Reason', type: 'text', value: ({ reasonCode }) => REASONS[reasonCode] },
    { name: 'by', title: 'Asked by', type: 'text', width: 150, value: ({ requestedBy }) => requestedBy },
    { name: 'at', title: 'Asked', type: 'time', value: ({ requestedAt }) => requestedAt },
    { name: 'state', title: 'State', type: 'state', width: 180, value: ({ state }) => state, states: CHANGE_STATES },
  ]
  return (
    <>
      <PageHeader title="Approvals" />
      <p role="status" className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="approvals"
        label="Approvals"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing waits for approval', next: <p>A change of a balance by hand appears here.</p> }}
        detail={{
          title: (change) => `Change of ${written(change)}`,
          body: (change) => (
            <>
              <dl className="cl-facts cl-facts-words">
                {change.offer ? (
                  <>
                    <dt>Offer</dt>
                    <dd>{change.offer}</dd>
                  </>
                ) : null}
                <dt>For</dt>
                <dd>{change.line ?? 'The whole account'}</dd>
                <dt>Note</dt>
                <dd>{change.note}</dd>
                {change.decidedBy ? (
                  <>
                    <dt>Decided by</dt>
                    <dd>{change.decidedBy}</dd>
                  </>
                ) : null}
              </dl>
              <p>
                <LinkButton to={`/console/customers/${change.customerId}?tab=balances&account=${change.accountId}`}>Open the balances</LinkButton>
              </p>
              <Decide
                change={change}
                onDone={(said) => {
                  setDone(said)
                  goTo({ open: undefined }, { keepPlace: true, replace: true })
                }}
              />
            </>
          ),
        }}
      />
    </>
  )
}
