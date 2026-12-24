import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import {
  getListNumbersQueryKey,
  getListSimsQueryKey,
  importNumbers,
  importSims,
  useListNumbers,
  useListSims,
  type ImportResult,
  type ListNumbersParams,
  type ListSimsParams,
  type PhoneNumber,
  type PhoneNumberPage,
  type SimCard,
  type SimCardPage,
} from '../generated/commerce'
import { usePerson } from '../session/person'
import { asFailure, ConfirmAction, DataTable, FilterBar, PageHeader, StateView, useAddress, useFormats, type Column, type Filter, type ListAnswer } from '../ui'
import { NUMBER_STATES, SIM_STATES, wordsOf } from './words'

const LEAST_DIGITS = 2
const MOST_DIGITS = 15

interface Kind<Row> {
  title: string
  importing: string
  name: string
  file: { head: string; example: string }
  send: (csv: string) => Promise<ImportResult>
  listKey: string
  states: { value: string; label: string }[]
  columns: Column<Row>[]
}

const lineOf =
  <Row extends { subscriptionId?: string }>(mayRead: boolean) =>
  ({ subscriptionId }: Row) =>
    mayRead && subscriptionId ? `/console/subscriptions/${subscriptionId}` : undefined

function Import({ title, file, send, onDone }: Pick<Kind<never>, 'file' | 'send'> & { title: string; onDone: (result: ImportResult) => void }) {
  const id = useId()
  const [chosen, setChosen] = useState<File>()
  const [turn, setTurn] = useState(0)

  async function run() {
    if (!chosen) return
    try {
      onDone(await send(await chosen.text()))
    } catch (thrown) {
      const { message, faults = [] } = asFailure(thrown)
      throw Object.assign(new Error(message), { faults: faults.map(({ pointer, detail }) => ({ pointer, detail: `Line ${pointer.slice(1)}: ${detail}` })) })
    }
  }

  return (
    <ConfirmAction
      safe
      action={title}
      object="from a CSV file"
      keep="Not now"
      blocked={!chosen}
      onClosed={() => {
        setChosen(undefined)
        setTurn(turn + 1)
      }}
      onConfirm={run}
      effect={() => (
        <>
          <p>
            The first line of the file reads <strong>{file.head}</strong>. Each line below looks like <strong>{file.example}</strong>. One file holds up to
            10,000 of them.
          </p>
          <div className="cl-field">
            <label htmlFor={id}>CSV file</label>
            <input
              id={id}
              type="file"
              key={turn}
              accept=".csv,text/csv"
              onClick={(event) => {
                event.currentTarget.value = ''
                setChosen(undefined)
              }}
              onChange={(event) => {
                setChosen(event.target.files?.[0])
              }}
            />
          </div>
        </>
      )}
    />
  )
}

function Stock<Row extends { id: string }>({
  kind,
  answer: { data, ...answer },
}: {
  kind: Kind<Row>
  answer: Omit<ListAnswer<Row>, 'data'> & { data: { items: Row[]; next?: string } | undefined }
}) {
  const client = useQueryClient()
  const { params } = useAddress()
  const { count } = useFormats()
  const mayImport = usePerson().permissions.includes('resource.import')
  const [result, setResult] = useState<ImportResult>()
  const { title, name, file, send, listKey, states, columns } = kind
  const filters: Filter[] = [
    { type: 'search', name: 'digits', label: 'Last digits' },
    { type: 'choice', name: 'state', label: 'State', options: states },
  ]
  return (
    <>
      <PageHeader
        title={title}
        action={
          mayImport ? (
            <Import
              title={kind.importing}
              file={file}
              send={send}
              onDone={(done) => {
                setResult(done)
                void client.invalidateQueries({ queryKey: [listKey] })
              }}
            />
          ) : null
        }
      />
      <p role="status" className={result ? 'cl-good' : 'cl-unseen'}>
        {result ? `${count(result.added)} added.${result.known > 0 ? ` ${count(result.known)} were here already.` : ''}` : ''}
      </p>
      <FilterBar filters={filters} />
      {isTooShort(params.get('digits')) ? (
        <StateView kind="empty" title="Write at least two digits">
          <p>The search looks at the end of the number.</p>
        </StateView>
      ) : (
        <DataTable<Row>
          name={name}
          label={title}
          answer={{ ...answer, data: data?.items }}
          columns={columns}
          rowId={({ id }) => id}
          next={data?.next}
          empty={{ title: 'Nothing in stock yet', next: mayImport ? <p>Import the first file with the button above.</p> : null }}
        />
      )}
    </>
  )
}

const digitsOf = (typed: string | null) => (typed ?? '').replace(/\D/g, '').slice(-MOST_DIGITS)

const isTooShort = (typed: string | null) => Boolean(typed) && digitsOf(typed).length < LEAST_DIGITS

function useWanted() {
  const { params } = useAddress()
  const { permissions } = usePerson()
  const [typed, state, after] = [params.get('digits'), params.get('state'), params.get('after')]
  const pattern = digitsOf(typed)
  return {
    wanted: { ...(pattern ? { pattern } : {}), ...(state === null ? {} : { state }), ...(after === null ? {} : { after }) },
    options: { query: { enabled: !isTooShort(typed) } },
    mayRead: permissions.includes('customer.read'),
  }
}

export function NumbersPage() {
  const { wanted, options, mayRead } = useWanted()
  const answer = useListNumbers<PhoneNumberPage, Error>(wanted as ListNumbersParams, options)
  const columns: Column<PhoneNumber>[] = [
    { name: 'number', title: 'Number', type: 'text', width: 220, value: ({ number }) => number, to: lineOf(mayRead) },
    { name: 'state', title: 'State', type: 'state', value: ({ state }) => state, states: NUMBER_STATES },
    { name: 'until', title: 'Until', type: 'time', value: ({ until }) => until },
  ]
  return (
    <Stock
      answer={answer}
      kind={{
        title: 'Phone numbers',
        importing: 'Import numbers',
        name: 'numbers',
        file: { head: 'number', example: '+9995550100' },
        send: importNumbers,
        listKey: getListNumbersQueryKey()[0],
        states: wordsOf(NUMBER_STATES),
        columns,
      }}
    />
  )
}

export function SimsPage() {
  const { wanted, options, mayRead } = useWanted()
  const answer = useListSims<SimCardPage, Error>(wanted as ListSimsParams, options)
  const columns: Column<SimCard>[] = [
    { name: 'iccid', title: 'Card number', type: 'text', width: 220, value: ({ iccid }) => iccid, to: lineOf(mayRead) },
    { name: 'state', title: 'State', type: 'state', value: ({ state }) => state, states: SIM_STATES },
  ]
  return (
    <Stock
      answer={answer}
      kind={{
        title: 'SIM cards',
        importing: 'Import SIM cards',
        name: 'sims',
        file: { head: 'iccid,supi', example: '899990000000000001,imsi-999700000000001' },
        send: importSims,
        listKey: getListSimsQueryKey()[0],
        states: wordsOf(SIM_STATES),
        columns,
      }}
    />
  )
}
