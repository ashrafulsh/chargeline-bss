import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Part } from '../catalog/Part'
import {
  getListUsageFilesQueryKey,
  getListUsageSourcesQueryKey,
  uploadUsageFile,
  useListUsageFiles,
  useListUsageSources,
  useReadUsageFile,
  type UsageFile,
  type UsageFilePage,
  type UsageSource,
  type UsageSourceList,
} from '../generated/mediation'
import {
  ConfirmAction,
  CountBar,
  DataTable,
  FilterBar,
  LinkButton,
  StatusTag,
  useAddress,
  useFormats,
  When,
  type Column,
  type Filter,
} from '../ui'
import { countsOf, everyText, FILE_STATES, gapsOf, isMoving, REFUSED, SOURCE_STATES, stateOfSource } from './words'

const EVERY_TWO_SECONDS = 2_000
const EVERY_HALF_MINUTE = 30_000
const WHOLE = 100
const MOST_BYTES = 64 * 1024 ** 2

export function UploadFile() {
  const id = useId()
  const client = useQueryClient()
  const { change } = useAddress()
  const [chosen, setChosen] = useState<File>()
  const isTooLarge = (chosen?.size ?? 0) > MOST_BYTES
  return (
    <ConfirmAction
      safe
      action="Upload file"
      object={chosen?.name ?? 'usage of the network'}
      keep="Not now"
      blocked={!chosen || isTooLarge}
      onClosed={() => {
        setChosen(undefined)
      }}
      onConfirm={async () => {
        if (!chosen) return
        const { id: file } = await uploadUsageFile({ file: chosen })
        await client.invalidateQueries({ queryKey: getListUsageFilesQueryKey() })
        void client.invalidateQueries({ queryKey: getListUsageSourcesQueryKey() })
        change({ open: file, source: undefined })
      }}
      effect={() => (
        <>
          <p>The file names its source and its number in the first line. It may have 64 MiB. A file that was given in before is refused.</p>
          <div className="cl-field">
            <label htmlFor={id}>Usage file</label>
            <input
              id={id}
              type="file"
              accept=".csv,.jsonl"
              onChange={(event) => {
                setChosen(event.target.files?.[0])
              }}
            />
          </div>
          {isTooLarge ? (
            <p role="alert" className="cl-danger">
              This file is larger than 64 MiB. Have the source send it in parts.
            </p>
          ) : null}
        </>
      )}
    />
  )
}

function Sources({ answer: { data, ...answer } }: { answer: ReturnType<typeof useListUsageSources<UsageSourceList, Error>> }) {
  const columns: Column<UsageSource>[] = [
    { name: 'code', title: 'Source', type: 'text', width: 150, value: ({ code }) => code },
    { name: 'state', title: 'State', type: 'state', width: 160, value: stateOfSource, states: SOURCE_STATES },
    { name: 'last', title: 'Last usage', type: 'time', value: ({ lastFileAt }) => lastFileAt },
    { name: 'number', title: 'Last number', type: 'text', width: 120, value: ({ lastSequence }) => lastSequence?.toString() },
    { name: 'every', title: 'Expected', type: 'text', width: 150, value: ({ expectedEveryMinutes }) => everyText(expectedEveryMinutes) },
    { name: 'gaps', title: 'Missing files', type: 'text', value: ({ gaps }) => gapsOf(gaps) },
  ]
  return (
    <DataTable
      name="usage-sources"
      label="Sources"
      condensed
      answer={{ ...answer, data: data?.items }}
      columns={columns}
      rowId={({ code }) => code}
      otherLists={['source']}
      empty={{ title: 'No source yet', next: <p>A source is a part of the network that sends files. It appears here when it is set up.</p> }}
    />
  )
}

function OneFile({ row }: { row: UsageFile }) {
  const { count } = useFormats()
  const { data: file = row } = useReadUsageFile<UsageFile, Error>(row.id, {
    query: { refetchInterval: ({ state }) => (isMoving(state.data ?? row) ? EVERY_TWO_SECONDS : false) },
  })
  return (
    <>
      {file.received ? (
        <section aria-label="Records of the file">
          <CountBar parts={countsOf(file)} of={file.records} />
        </section>
      ) : null}
      <dl className="cl-facts cl-facts-words">
        <dt>State</dt>
        <dd>
          <StatusTag state={file.state} states={FILE_STATES} />
        </dd>
        {file.rejectReason ? (
          <>
            <dt>Why it was refused</dt>
            <dd role="alert">
              {REFUSED[file.rejectReason]}
              {file.rejectLine === undefined ? '' : ` See line ${count(file.rejectLine)}.`} No record of it was used.
            </dd>
          </>
        ) : null}
        <dt>Records</dt>
        <dd>{file.records === undefined ? 'Not counted' : `${count(file.received)} of ${count(file.records)} read`}</dd>
        <dt>Source and number</dt>
        <dd>
          {file.source}, {file.sequence}
        </dd>
        <dt>Size</dt>
        <dd>{count(file.size)} bytes</dd>
        <dt>Given in</dt>
        <dd>
          <When at={file.receivedAt} /> by {file.uploadedBy}
        </dd>
        {file.finishedAt ? (
          <>
            <dt>Finished</dt>
            <dd>
              <When at={file.finishedAt} />
            </dd>
          </>
        ) : null}
        <dt>SHA-256</dt>
        <dd className="cl-figures">{file.sha256}</dd>
      </dl>
      {file.suspended > 0 ? (
        <p>
          <LinkButton to="/console/mediation?tab=suspense">See the suspense</LinkButton>
        </p>
      ) : null}
    </>
  )
}

const progressOf = ({ state, received, records }: UsageFile) =>
  state === 'PROCESSING' && records ? `${String(Math.floor((received / records) * WHOLE))} %` : undefined

const COLUMNS: Column<UsageFile>[] = [
  { name: 'at', title: 'Given in', type: 'time', value: ({ receivedAt }) => receivedAt },
  { name: 'source', title: 'Source', type: 'text', width: 130, value: ({ source }) => source },
  { name: 'number', title: 'Number', type: 'text', width: 90, value: ({ sequence }) => String(sequence) },
  { name: 'state', title: 'State', type: 'state', width: 150, value: ({ state }) => state, states: FILE_STATES, note: progressOf },
  { name: 'counts', title: 'Records', type: 'counts', value: countsOf },
  { name: 'name', title: 'File', type: 'text', value: ({ name }) => name },
]

export function Files() {
  const { params } = useAddress()
  const sources = useListUsageSources<UsageSourceList, Error>({ query: { refetchInterval: EVERY_HALF_MINUTE } })
  const wanted = Object.fromEntries(['source', 'after'].flatMap((name) => (params.get(name) ? [[name, params.get(name)]] : [])))
  const { data, ...answer } = useListUsageFiles<UsageFilePage, Error>(wanted, {
    query: { refetchInterval: ({ state }) => (state.data?.items.some(isMoving) ? EVERY_TWO_SECONDS : EVERY_HALF_MINUTE) },
  })
  const filters: Filter[] = [
    { type: 'choice', name: 'source', label: 'Source', options: (sources.data?.items ?? []).map(({ code }) => ({ value: code, label: code })) },
  ]
  return (
    <>
      <Part title="Sources">
        <Sources answer={sources} />
      </Part>
      <Part title="Files">
        <FilterBar filters={filters} />
        <DataTable
          name="usage-files"
          label="Files"
          answer={{ ...answer, data: data?.items }}
          columns={COLUMNS}
          rowId={({ id }) => id}
          next={data?.next}
          otherLists={['tab']}
          empty={{ title: 'No file yet', next: <p>Upload the first file with the button above.</p> }}
          detail={{ title: ({ name }) => name, body: (row) => <OneFile row={row} /> }}
        />
      </Part>
    </>
  )
}
