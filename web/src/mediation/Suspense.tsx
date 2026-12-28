import { useQueryClient } from '@tanstack/react-query'
import { Fragment, useId, useState } from 'react'
import {
  exportSuspense,
  getListSuspenseQueryKey,
  getListUsageFilesQueryKey,
  getReadSuspenseSummaryQueryKey,
  reprocessSuspense,
  requestDiscard,
  SuspenseFixIdentifierKind,
  useListSuspense,
  useReadSuspenseRecord,
  useReadSuspenseSummary,
  type ListSuspenseParams,
  type ReprocessResult,
  type SuspenseDetail,
  type SuspenseFix,
  type SuspenseGroup,
  type SuspenseItem,
  type SuspensePage,
  type SuspenseReason,
  type SuspenseSummary,
} from '../generated/mediation'
import {
  asFailure,
  ConfirmAction,
  DataTable,
  ExportCsv,
  FilterBar,
  Flex,
  Input,
  LinkButton,
  Select,
  StateView,
  useAddress,
  useFormats,
  When,
  type Column,
  type Filter,
} from '../ui'
import { amountOf, choicesOf, IDENTIFIERS, serviceOf, SUSPENSE_REASONS, SUSPENSE_STATES } from './words'

const EVERY_HALF_MINUTE = 30_000
const AT_ONCE = 10_000
const REPAIRABLE: SuspenseReason[] = ['UNKNOWN_IDENTIFIER', 'NO_OWNER_AT_TIME', 'UNKNOWN_RATING_GROUP', 'BAD_VALUE']
const READ_ONCE = { staleTime: Infinity, gcTime: 0, refetchOnWindowFocus: false, refetchOnReconnect: false } as const
const FILTERS: Filter[] = [{ type: 'choice', name: 'reason', label: 'Reason', options: choicesOf(SUSPENSE_REASONS) }]

type Said = (said: string) => void

function useLatest() {
  const client = useQueryClient()
  return () => {
    for (const queryKey of [getListSuspenseQueryKey(), getReadSuspenseSummaryQueryKey(), getListUsageFilesQueryKey()]) {
      void client.invalidateQueries({ queryKey })
    }
  }
}

function useOutcome() {
  const { count } = useFormats()
  return ({ accepted, duplicate, suspended }: ReprocessResult) =>
    `${count(accepted)} accepted, ${count(duplicate)} duplicate, ${count(suspended)} still in suspense.`
}

function Reasons({ groups, onDone }: { groups: SuspenseGroup[]; onDone: Said }) {
  const { count } = useFormats()
  const latest = useLatest()
  const outcome = useOutcome()
  const recordsOf = (records: number) => (records === 1 ? '1 record' : `${count(Math.min(records, AT_ONCE))} records`)
  return (
    <div className="cl-wide" role="region" aria-label="Reasons" tabIndex={0}>
      <table className="cl-bill" aria-label="Records by reason">
        <thead>
          <tr>
            <th scope="col">Reason</th>
            <th scope="col">Records</th>
            <th scope="col">Oldest</th>
            <th scope="col">Repair</th>
          </tr>
        </thead>
        <tbody>
          {groups.map(({ reason, records, oldestAt }) => {
            const { word, text } = SUSPENSE_REASONS[reason]
            return (
              <tr key={reason}>
                <td>
                  <div className="cl-bill-item">
                    <span className="cl-bill-title">{word}</span>
                    <span className="cl-muted">{text}</span>
                  </div>
                </td>
                <td className="cl-figures">{count(records)}</td>
                <td>
                  <When at={oldestAt} plain />
                </td>
                <td>
                  <Flex gap="small" justify="end">
                    <ConfirmAction
                      safe
                      action="Try again"
                      name={`Try again: ${word}`}
                      object={`${recordsOf(records)}, ${word.toLowerCase()}`}
                      keep="Not now"
                      effect="Each record is checked again. One that still cannot be used stays here."
                      onConfirm={async () => {
                        try {
                          onDone(outcome(await reprocessSuspense({ reason })))
                        } finally {
                          latest()
                        }
                      }}
                    />
                    <ConfirmAction
                      action="Ask to discard"
                      name={`Ask to discard: ${word}`}
                      object={`${recordsOf(records)}, ${word.toLowerCase()}`}
                      askReason
                      effect="Nobody will be charged for them. Another person has to approve it within 7 days."
                      onConfirm={async (note) => {
                        const { records: asked } = await requestDiscard({ reason, note })
                        onDone(`Asked to discard ${recordsOf(asked)}.`)
                        latest()
                      }}
                    />
                  </Flex>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}

function Repair({ detail: { record, raw, fix }, onDone }: { detail: SuspenseDetail; onDone: Said }) {
  const ids = [useId(), useId(), useId()]
  const latest = useLatest()
  const outcome = useOutcome()
  const kinds: string[] = Object.values(SuspenseFixIdentifierKind)
  const before = { kind: fix?.identifierKind ?? raw.identifierKind, identifier: fix?.identifier ?? raw.identifier, group: fix?.ratingGroup ?? raw.ratingGroup }
  const [kind, setKind] = useState(before.kind)
  const [identifier, setIdentifier] = useState(before.identifier)
  const [group, setGroup] = useState(before.group)
  const isNewLine = kind !== before.kind || identifier.trim() !== before.identifier
  const changes: SuspenseFix = {
    ...(isNewLine ? { identifierKind: kind as SuspenseFixIdentifierKind, identifier: identifier.trim() } : {}),
    ...(group.trim() === before.group ? {} : { ratingGroup: group.trim() }),
  }
  const isChanged = Object.keys(changes).length > 0
  const isWrong = (isNewLine && (!identifier.trim() || !kinds.includes(kind))) || ('ratingGroup' in changes && !/^\d{1,9}$/.test(group.trim()))
  const sorted = SUSPENSE_REASONS[record.reason]
  return (
    <>
      {REPAIRABLE.includes(record.reason) ? (
        <>
          <div className="cl-field">
            <label htmlFor={ids[0]}>Kind of identifier</label>
            <Select id={ids[0]} value={kind} options={Object.entries(IDENTIFIERS).map(([value, label]) => ({ value, label }))} onChange={setKind} />
          </div>
          <div className="cl-field">
            <label htmlFor={ids[1]}>Identifier of the line</label>
            <Input
              id={ids[1]}
              value={identifier}
              maxLength={40}
              autoComplete="off"
              onChange={(event) => {
                setIdentifier(event.target.value)
              }}
            />
          </div>
          <div className="cl-field">
            <label htmlFor={ids[2]}>Rating group</label>
            <Input
              id={ids[2]}
              value={group}
              maxLength={9}
              inputMode="numeric"
              autoComplete="off"
              onChange={(event) => {
                setGroup(event.target.value)
              }}
            />
          </div>
        </>
      ) : null}
      <Flex wrap gap="small">
        <ConfirmAction
          safe
          action={isChanged ? 'Repair and try again' : 'Try again'}
          object={record.recordId}
          keep="Not now"
          disabled={isWrong}
          effect={isChanged ? 'The record is used with the new values. What the source sent is kept beside them.' : 'The record is checked again as it is.'}
          onConfirm={async () => {
            try {
              onDone(outcome(await reprocessSuspense({ ids: [record.id], ...(isChanged ? { fix: changes } : {}) })))
            } finally {
              latest()
            }
          }}
        />
        <ConfirmAction
          action="Ask to discard"
          object={`${record.recordId}, ${sorted.word.toLowerCase()}`}
          askReason
          effect="Nobody will be charged for it. Another person has to approve it within 7 days."
          onConfirm={async (note) => {
            await requestDiscard({ ids: [record.id], note })
            onDone('Asked to discard 1 record.')
            latest()
          }}
        />
      </Flex>
    </>
  )
}

function OneRecord({ row, onDone }: { row: SuspenseItem; onDone: Said }) {
  const { data, error, refetch } = useReadSuspenseRecord<SuspenseDetail, Error>(row.id, { query: READ_ONCE })
  if (!data) {
    return error ? (
      <StateView kind="error" title="The record could not be loaded" failure={asFailure(error)} onRetry={refetch} />
    ) : (
      <StateView kind="loading" label="Loading the record" />
    )
  }
  const { raw, record, fix } = data
  const fields: [name: string, value: string | undefined][] = [
    ['Identifier', `${raw.identifierKind} ${raw.identifier}`],
    ['Repaired identifier', fix?.identifier && `${fix.identifierKind ?? ''} ${fix.identifier}`],
    ['Rating group', raw.ratingGroup],
    ['Repaired rating group', fix?.ratingGroup],
    ['Start', raw.start],
    ['Seconds', raw.seconds],
    ['Bytes up', raw.uplink],
    ['Bytes down', raw.downlink],
    ['Other units', raw.otherUnits],
    ['Network', raw.network],
    ['Charging id', raw.chargingId],
    ['Part', `${raw.part} ${raw.last}`],
    ['File', record.fileName ?? 'None, it came alone'],
  ]
  return (
    <>
      <p>{SUSPENSE_REASONS[record.reason].text}</p>
      <dl className="cl-facts cl-facts-words">
        {fields.map(([name, value]) =>
          value ? (
            <Fragment key={name}>
              <dt>{name}</dt>
              <dd>{value}</dd>
            </Fragment>
          ) : null,
        )}
        {record.nextTryAt ? (
          <>
            <dt>Tried again by itself</dt>
            <dd>
              <When at={record.nextTryAt} />
            </dd>
          </>
        ) : null}
      </dl>
      {record.state === 'OPEN' ? <Repair detail={data} onDone={onDone} /> : null}
      {record.state === 'DISCARD_ASKED' ? <p>Somebody asked to discard this record. Another person has to decide first.</p> : null}
    </>
  )
}

export function Suspense() {
  const { params, change } = useAddress()
  const { about } = useFormats()
  const [done, setDone] = useState('')
  const summary = useReadSuspenseSummary<SuspenseSummary, Error>({ query: { refetchInterval: EVERY_HALF_MINUTE } })
  const reason = params.get('reason') as SuspenseReason | null
  const after = params.get('after')
  const chosen = reason ? { reason } : {}
  const wanted: ListSuspenseParams = { ...chosen, ...(after ? { after } : {}) }
  const { data, ...answer } = useListSuspense<SuspensePage, Error>(wanted, { query: { refetchInterval: EVERY_HALF_MINUTE } })
  const columns: Column<SuspenseItem>[] = [
    { name: 'reason', title: 'Reason', type: 'text', width: 200, value: (item) => SUSPENSE_REASONS[item.reason].word },
    { name: 'record', title: 'Record', type: 'text', value: ({ recordId }) => recordId },
    { name: 'source', title: 'Source', type: 'text', width: 130, value: ({ source }) => source },
    { name: 'service', title: 'Service', type: 'text', width: 150, value: serviceOf },
    { name: 'units', title: 'Amount', type: 'text', width: 120, value: (item) => amountOf(item, about) },
    { name: 'state', title: 'State', type: 'state', width: 160, value: ({ state }) => state, states: SUSPENSE_STATES },
    { name: 'at', title: 'Since', type: 'time', value: ({ receivedAt }) => receivedAt },
  ]
  const groups = summary.data?.items ?? []
  return (
    <>
      <p role="status" className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      {summary.error && !summary.data ? (
        <StateView kind="error" title="The reasons could not be loaded" failure={asFailure(summary.error)} onRetry={summary.refetch} />
      ) : null}
      {groups.length > 0 ? <Reasons groups={groups} onDone={setDone} /> : null}
      <Flex wrap justify="space-between" align="end" gap="small">
        <FilterBar filters={FILTERS} />
        {groups.length > 0 ? <ExportCsv file="suspense.csv" load={() => exportSuspense(chosen)} /> : null}
      </Flex>
      <DataTable
        name="suspense"
        label="Suspense"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        otherLists={['tab']}
        empty={{
          title: 'Nothing waits for a repair',
          next: <LinkButton to="/console/mediation">See the files</LinkButton>,
        }}
        detail={{
          title: ({ recordId }) => recordId,
          body: (row) => (
            <OneRecord
              key={row.id}
              row={row}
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
