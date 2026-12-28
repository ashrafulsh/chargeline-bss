import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { onlyOnce } from '../api/request'
import {
  approveDiscard,
  DiscardState,
  getListDiscardRequestsQueryKey,
  rejectDiscard,
  useListDiscardRequests,
  type DiscardCount,
  type DiscardPage,
  type DiscardRequest,
  type ListDiscardRequestsParams,
} from '../generated/mediation'
import { usePerson } from '../session/person'
import { ConfirmAction, DataTable, FilterBar, Flex, PageHeader, useAddress, useFormats, When, type Column, type Filter } from '../ui'
import { choicesOf, DISCARD_STATES, nameOfReason } from './words'

const EVERY_HALF_MINUTE = 30_000

const FILTERS: Filter[] = [{ type: 'choice', name: 'state', label: 'State', options: choicesOf(DISCARD_STATES), initial: DiscardState.OPEN }]

function useRecords() {
  const { count } = useFormats()
  return ({ records }: { records: number }) => (records === 1 ? '1 record' : `${count(records)} records`)
}

function Decide({ asked, onDone }: { asked: DiscardRequest; onDone: (said: string) => void }) {
  const client = useQueryClient()
  const { username } = usePerson()
  const records = useRecords()
  const [keys] = useState({ approve: onlyOnce(), reject: onlyOnce() })

  const decide = (send: () => Promise<unknown>, said: string) => async () => {
    try {
      await send()
      onDone(said)
    } finally {
      void client.invalidateQueries({ queryKey: getListDiscardRequestsQueryKey() })
    }
  }

  if (asked.state !== 'OPEN') return null
  if (asked.requestedBy === username) return <p>You asked for this yourself. Another person has to decide.</p>
  return (
    <Flex wrap gap="small">
      <ConfirmAction
        action="Approve"
        object={`discard ${records(asked)}`}
        effect="The records are given up for good. Nobody is ever charged for them."
        onConfirm={decide(() => approveDiscard(asked.id, keys.approve), 'The records were discarded.')}
      />
      <ConfirmAction
        safe
        action="Reject"
        object={`keep ${records(asked)}`}
        keep="Not now"
        effect="The records go back to the suspense and can be repaired."
        onConfirm={decide(() => rejectDiscard(asked.id, keys.reject), 'The records stay in suspense.')}
      />
    </Flex>
  )
}

function OneRequest({ asked, onDone }: { asked: DiscardRequest; onDone: (said: string) => void }) {
  const { count, day } = useFormats()
  const listed = (counts: DiscardCount[], nameOf: (name: string) => string) =>
    counts.map(({ name, records }) => `${nameOf(name)}: ${count(records)}`).join(', ')
  return (
    <>
      <dl className="cl-facts cl-facts-words">
        <dt>Note</dt>
        <dd>{asked.note}</dd>
        <dt>Reasons</dt>
        <dd>{listed(asked.reasons, nameOfReason)}</dd>
        <dt>Sources</dt>
        <dd>{listed(asked.sources, (name) => name)}</dd>
        <dt>Days of use</dt>
        <dd>{asked.firstDay === asked.lastDay ? day(asked.firstDay) : `${day(asked.firstDay)} to ${day(asked.lastDay)}`}</dd>
        <dt>Asked by</dt>
        <dd>
          {asked.requestedBy}, <When at={asked.requestedAt} />
        </dd>
        {asked.decidedBy && asked.decidedAt ? (
          <>
            <dt>Decided by</dt>
            <dd>
              {asked.decidedBy}, <When at={asked.decidedAt} />
            </dd>
          </>
        ) : null}
      </dl>
      <Decide asked={asked} onDone={onDone} />
    </>
  )
}

export function DiscardsPage() {
  const { params, change } = useAddress()
  const records = useRecords()
  const [done, setDone] = useState('')
  const after = params.get('after')
  const wanted = { state: params.get('state') ?? DiscardState.OPEN, ...(after ? { after } : {}) } as ListDiscardRequestsParams
  const { data, ...answer } = useListDiscardRequests<DiscardPage, Error>(wanted, { query: { refetchInterval: EVERY_HALF_MINUTE } })
  const columns: Column<DiscardRequest>[] = [
    { name: 'records', title: 'Records', type: 'text', width: 150, value: records },
    { name: 'note', title: 'Note', type: 'text', value: ({ note }) => note },
    { name: 'by', title: 'Asked by', type: 'text', width: 150, value: ({ requestedBy }) => requestedBy },
    { name: 'at', title: 'Asked', type: 'time', value: ({ requestedAt }) => requestedAt },
    { name: 'state', title: 'State', type: 'state', width: 180, value: ({ state }) => state, states: DISCARD_STATES },
  ]
  return (
    <>
      <PageHeader title="Discard requests" />
      <p role="status" className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="discards"
        label="Discard requests"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing waits for approval', next: <p>A request to give up usage records appears here.</p> }}
        detail={{
          title: (asked) => `Discard ${records(asked)}`,
          body: (asked) => (
            <OneRequest
              asked={asked}
              onDone={(said) => {
                setDone(said)
                change({ open: undefined }, { keepPlace: true, replace: true })
              }}
            />
          ),
        }}
      />
    </>
  )
}
