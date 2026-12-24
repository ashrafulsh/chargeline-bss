import { useState } from 'react'
import {
  exportAudit,
  useReadAuditEntry,
  useReadVerification,
  useSearchAudit,
  useVerifyAudit,
  type AuditDetail,
  type AuditItem,
  type AuditPage as Entries,
  type ChainResult,
  type ExportAuditParams,
  type Verification,
} from '../generated/insight'
import {
  asFailure,
  Button,
  Changes,
  DataTable,
  FilterBar,
  Flex,
  IdText,
  PageHeader,
  StateView,
  StatusTag,
  useAddress,
  When,
  type Column,
  type Filter,
  type StateMap,
} from '../ui'

const LOOK_AGAIN_MILLIS = 1000
const GIVE_UP_MILLIS = 10 * 60_000
const READ_ONCE = { refetchOnWindowFocus: false, refetchOnReconnect: false } as const

const FILTERS = [
  { type: 'search', name: 'actor', label: 'Person', whole: 'Full username' },
  { type: 'search', name: 'subjectId', label: 'Changed', whole: 'Full name or number' },
  { type: 'search', name: 'action', label: 'What', whole: 'As in the list' },
  { type: 'date', name: 'from', label: 'From' },
  { type: 'date', name: 'to', label: 'To' },
] as const satisfies Filter[]

const COLUMNS: Column<AuditItem>[] = [
  { name: 'at', title: 'When', type: 'time', value: ({ at }) => at },
  { name: 'actor', title: 'Person', type: 'text', width: 220, value: ({ actorId }) => actorId },
  { name: 'action', title: 'What', type: 'text', width: 220, value: ({ action }) => action },
  { name: 'subject', title: 'Changed', type: 'text', value: ({ subjectId }) => subjectId },
]

const FAULTS: Record<NonNullable<ChainResult['fault']>, string> = {
  GAP: 'is missing',
  CHANGED: 'was changed afterwards',
  REPEATED: 'is there twice',
  STRAY: 'belongs to no chain',
}

const CHAIN_STATES: StateMap = {
  whole: { word: 'whole', tone: 'good' },
  broken: { word: 'broken', tone: 'danger' },
}

function useSearch(): ExportAuditParams {
  const { params } = useAddress()
  return Object.fromEntries(FILTERS.flatMap(({ name }) => (params.get(name) ? [[name, params.get(name)]] : [])))
}

function Entry({ id }: { id: string }) {
  const { data, error, refetch } = useReadAuditEntry<AuditDetail, Error>(id, { query: { ...READ_ONCE, staleTime: Infinity } })
  if (!data) {
    return error ? (
      <StateView kind="error" title="This entry could not be loaded" failure={asFailure(error)} onRetry={refetch} />
    ) : (
      <StateView kind="loading" shape="text" label="Loading the entry" />
    )
  }
  const { entry, before, after, sourceIp, traceId, traceAddress } = data
  return (
    <>
      <Changes before={before} after={after} />
      <dl className="cl-facts">
        <dt>Changed</dt>
        <dd>
          {entry.subjectId} ({entry.subjectType})
        </dd>
        <dt>Person</dt>
        <dd>{entry.actorId}</dd>
        {entry.role ? (
          <>
            <dt>Role</dt>
            <dd>{entry.role}</dd>
          </>
        ) : null}
        <dt>When</dt>
        <dd>
          <When at={entry.at} />
        </dd>
        {entry.reason ? (
          <>
            <dt>Reason</dt>
            <dd>{entry.reason}</dd>
          </>
        ) : null}
        {sourceIp ? (
          <>
            <dt>Address</dt>
            <dd>{sourceIp}</dd>
          </>
        ) : null}
        <dt>Entry</dt>
        <dd>
          {entry.seq} of {entry.service}
        </dd>
        {traceId ? (
          <>
            <dt>Trace</dt>
            <dd>
              <IdText id={traceId} />
              {traceAddress ? (
                <a href={traceAddress} target="_blank" rel="noreferrer">
                  Open the trace
                </a>
              ) : null}
            </dd>
          </>
        ) : null}
      </dl>
    </>
  )
}

function Chain({ service, entries, brokenAt, fault }: ChainResult) {
  return (
    <>
      <dt>{service}</dt>
      <dd>
        <Flex wrap gap="small">
          <StatusTag state={fault ? 'broken' : 'whole'} states={CHAIN_STATES} />
          {fault ? `Entry ${String(brokenAt)} ${FAULTS[fault]}` : `Entries 1 to ${String(entries)}`}
        </Flex>
      </dd>
    </>
  )
}

function CheckResult({ id }: { id: string }) {
  const [since] = useState(() => Date.now())
  const { data, error, dataUpdatedAt } = useReadVerification<Verification, Error>(id, {
    query: {
      refetchInterval: ({ state }) => (state.error || state.data?.finishedAt || state.dataUpdatedAt - since > GIVE_UP_MILLIS ? false : LOOK_AGAIN_MILLIS),
    },
  })
  if (error) {
    return (
      <p role="alert" className="cl-danger">
        The result cannot be read. {asFailure(error).message}
      </p>
    )
  }
  if (!data?.finishedAt && dataUpdatedAt - since > GIVE_UP_MILLIS) {
    return (
      <p role="alert" className="cl-danger">
        The check did not finish within 10 minutes. Start it again, and tell the person who runs Chargeline if that does not help.
      </p>
    )
  }
  if (!data?.finishedAt) return <p role="status">Checking every entry. You can go on working.</p>
  const chains = data.chains ?? []
  const broken = chains.some(({ fault }) => fault)
  return (
    <section aria-label="Result of the check" role={broken ? 'alert' : 'status'}>
      {broken ? <p className="cl-danger">The trail is not whole. Change nothing and tell the person who runs Chargeline.</p> : null}
      {chains.length === 0 ? <p>There is no entry to check yet.</p> : null}
      <dl className="cl-facts">
        {chains.map((chain) => (
          <Chain key={chain.service} {...chain} />
        ))}
      </dl>
    </section>
  )
}

function save(file: Blob) {
  const address = URL.createObjectURL(file)
  Object.assign(document.createElement('a'), { href: address, download: 'audit-trail.csv' }).click()
  URL.revokeObjectURL(address)
}

function Export({ search }: { search: ExportAuditParams }) {
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<string>()
  const run = async () => {
    setRunning(true)
    setFailure(undefined)
    try {
      save(await exportAudit(search))
    } catch (thrown) {
      setFailure(asFailure(thrown).message)
    } finally {
      setRunning(false)
    }
  }
  return (
    <>
      {failure ? (
        <span role="alert" className="cl-danger">
          Nothing was exported. {failure}
        </span>
      ) : null}
      <Button loading={running} onClick={() => void run()}>
        Export CSV
      </Button>
    </>
  )
}

export function AuditPage() {
  const after = useAddress().params.get('after')
  const search = useSearch()
  const { data, ...answer } = useSearchAudit<Entries, Error>(after === null ? search : { ...search, after }, { query: READ_ONCE })
  const check = useVerifyAudit<Error>()
  return (
    <>
      <PageHeader
        title="Audit trail"
        action={
          <Flex wrap align="center" gap="small">
            <Button
              loading={check.isPending}
              onClick={() => {
                check.mutate()
              }}
            >
              Check the trail
            </Button>
            <Export search={search} />
          </Flex>
        }
      />
      {check.error ? (
        <p role="alert" className="cl-danger">
          The check did not start. {asFailure(check.error).message}
        </p>
      ) : null}
      {check.data ? <CheckResult key={check.data.id} id={check.data.id} /> : null}
      <FilterBar filters={FILTERS} />
      <DataTable
        name="audit"
        label="Audit trail"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing was changed yet', next: <p>Every change of your operator appears here with the person who made it.</p> }}
        detail={{ title: ({ action }) => action, body: ({ id }) => <Entry key={id} id={id} /> }}
      />
    </>
  )
}
