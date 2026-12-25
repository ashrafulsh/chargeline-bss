import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { oncePerContent } from '../api/request'
import {
  getListFalloutCasesQueryKey,
  retryFalloutCases,
  useListFalloutCases,
  type FalloutEntry,
  type FalloutPage as Page,
  type ListFalloutCasesParams,
} from '../generated/commerce'
import { ConfirmAction, DataTable, FilterBar, PageHeader, useAddress, useFormats, type Column, type Filter } from '../ui'
import { CASE_STATES, CODES, DUE, dueOf, stepOf } from './words'

const EVERY_HALF_MINUTE = 30_000
const SEGMENTS = { CONSUMER: 'Consumer', BUSINESS: 'Business' }

const FILTERS: Filter[] = [
  { type: 'choice', name: 'code', label: 'Reason', options: Object.entries(CODES).map(([value, { word }]) => ({ value, label: word })) },
  { type: 'choice', name: 'state', label: 'State', options: Object.entries(CASE_STATES).map(([value, { word }]) => ({ value, label: word })) },
]

function columnsFor(moment: (at: string) => string): Column<FalloutEntry>[] {
  return [
    { name: 'order', title: 'Order', type: 'text', width: 115, value: ({ orderNumber }) => orderNumber, to: ({ id }) => `/console/fallout/${id}` },
    { name: 'code', title: 'Reason', type: 'text', width: 150, value: ({ code }) => CODES[code].word },
    { name: 'step', title: 'Step', type: 'text', width: 175, value: stepOf },
    { name: 'customer', title: 'Customer', type: 'text', value: ({ customer }) => customer },
    { name: 'segment', title: 'Segment', type: 'text', width: 100, value: ({ segment }) => SEGMENTS[segment] },
    {
      name: 'due',
      title: 'Due',
      type: 'state',
      width: 290,
      value: (entry) => (entry.state === 'RESOLVED' ? null : dueOf(entry)),
      states: DUE,
      note: ({ dueAt }) => moment(dueAt),
    },
    { name: 'assignee', title: 'Taken by', type: 'text', width: 130, value: ({ assignee }) => assignee },
    { name: 'opened', title: 'Stuck since', type: 'time', value: ({ openedAt }) => openedAt },
  ]
}

function TryAllAgain({ cases, onDone }: { cases: FalloutEntry[]; onDone: (said: string) => void }) {
  const client = useQueryClient()
  const { count } = useFormats()
  const [once, startAnew] = useState(oncePerContent)
  const ids = cases.map(({ id }) => id)
  return (
    <ConfirmAction
      safe
      action="Try all again"
      object={cases.length === 1 ? '1 order' : `${count(cases.length)} orders`}
      keep="Not now"
      effect="Every case on this page is tried again. A case that needs another repair stays as it is."
      onConfirm={async () => {
        const { again, left } = await retryFalloutCases({ ids }, once({ ids }))
        startAnew(oncePerContent)
        onDone(`${count(again)} tried again.${left.length > 0 ? ` ${count(left.length)} need another repair.` : ''}`)
        await client.invalidateQueries({ queryKey: getListFalloutCasesQueryKey() })
      }}
    />
  )
}

export function FalloutPage() {
  const { params } = useAddress()
  const { moment } = useFormats()
  const [done, setDone] = useState('')
  const wanted = Object.fromEntries(['state', 'code', 'after'].flatMap((name) => (params.get(name) ? [[name, params.get(name)]] : [])))
  const { data, ...answer } = useListFalloutCases<Page, Error>(wanted as ListFalloutCasesParams, { query: { refetchInterval: EVERY_HALF_MINUTE } })
  const open = data?.items.filter(({ state }) => state !== 'RESOLVED') ?? []
  return (
    <>
      <PageHeader title="Stuck orders" {...(open.length > 0 ? { action: <TryAllAgain cases={open} onDone={setDone} /> } : {})} />
      <p role="status" className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="fallout"
        label="Stuck orders"
        answer={{ ...answer, data: data?.items }}
        columns={columnsFor(moment)}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing is stuck', next: <p>An order that cannot go on by itself appears here.</p> }}
      />
    </>
  )
}
