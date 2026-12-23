import { useQueryClient } from '@tanstack/react-query'
import {
  getListDeadLettersQueryKey,
  ListDeadLettersSource,
  replayDeadLetter,
  useListDeadLetters,
  type DeadLetter,
  type DeadLetterList,
} from '../generated/ops'
import { ConfirmAction, DataTable, FilterBar, IdText, PageHeader, useAddress, When, type Column, type Filter } from '../ui'

const MOST = 100
const SERVICES = ['commerce', 'charging', 'mediation', 'billing', 'insight'] as const
const SOURCES = Object.values(ListDeadLettersSource)

type Service = (typeof SERVICES)[number]

const CHOICES: Filter[] = [
  {
    type: 'choice',
    name: 'service',
    label: 'Service',
    initial: SERVICES[0],
    options: SERVICES.map((service) => ({ value: service, label: service.charAt(0).toUpperCase() + service.slice(1) })),
  },
  {
    type: 'choice',
    name: 'source',
    label: 'Kind',
    initial: SOURCES[0],
    options: [
      { value: 'kafka', label: 'Events (Kafka)' },
      { value: 'rabbit', label: 'Jobs (RabbitMQ)' },
    ],
  },
]

const COLUMNS: Column<DeadLetter>[] = [
  { name: 'target', title: 'Came from', type: 'text', width: 240, value: ({ target }) => target },
  { name: 'reason', title: 'Reason', type: 'text', value: ({ reason }) => reason },
  { name: 'tries', title: 'Tries', type: 'text', width: 80, value: ({ tries }) => tries?.toString() },
  { name: 'failedAt', title: 'Failed', type: 'time', value: ({ failedAt }) => failedAt },
]

function known<T extends string>(all: readonly T[], wanted: string | null): T {
  return all.find((one) => one === wanted) ?? (all[0] as T)
}

function Letter({ service, letter }: { service: Service; letter: DeadLetter }) {
  const client = useQueryClient()
  const { change } = useAddress()
  const { id, target, consumer, type, tenantId, key, occurredAt, failedAt, tries, reason, data } = letter
  return (
    <>
      <dl className="cl-facts">
        <dt>Came from</dt>
        <dd>{target}</dd>
        {consumer ? (
          <>
            <dt>Refused by</dt>
            <dd>{consumer}</dd>
          </>
        ) : null}
        <dt>Reason</dt>
        <dd>{reason}</dd>
        {tries === undefined ? null : (
          <>
            <dt>Tries</dt>
            <dd>{tries}</dd>
          </>
        )}
        {occurredAt ? (
          <>
            <dt>Happened</dt>
            <dd>
              <When at={occurredAt} />
            </dd>
          </>
        ) : null}
        {failedAt ? (
          <>
            <dt>Failed</dt>
            <dd>
              <When at={failedAt} />
            </dd>
          </>
        ) : null}
        {key ? (
          <>
            <dt>Key</dt>
            <dd>{key}</dd>
          </>
        ) : null}
        {tenantId ? (
          <>
            <dt>Operator</dt>
            <dd>
              <IdText id={tenantId} />
            </dd>
          </>
        ) : null}
      </dl>
      <section aria-label="Content">
        {data === undefined ? (
          <p>The message cannot be read. A replay fails until its sender is repaired.</p>
        ) : (
          <>
            <pre className="cl-long-text">{JSON.stringify(data, null, 2)}</pre>
            <p className="cl-muted">Protected values are shown as ***.</p>
          </>
        )}
      </section>
      <ConfirmAction
        action="Replay"
        object={type ?? target}
        effect="The message is handled again. What it did before is not done a second time."
        askReason
        onConfirm={async (why) => {
          await replayDeadLetter(service, id, { reason: why })
          change({ open: undefined }, { keepPlace: true, replace: true })
          await client.invalidateQueries({ queryKey: getListDeadLettersQueryKey(service) })
        }}
      />
    </>
  )
}

export function DeadLettersPage() {
  const { params } = useAddress()
  const service = known(SERVICES, params.get('service'))
  const source = known(SOURCES, params.get('source'))
  const { data, ...answer } = useListDeadLetters<DeadLetterList, Error>(service, { source, limit: MOST })
  return (
    <>
      <PageHeader title="Dead letters" />
      <FilterBar filters={CHOICES} />
      <DataTable
        name="dead-letters"
        label="Dead letters"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        otherLists={['service', 'source']}
        empty={{ title: 'No dead letters', next: <p>Every {source === 'kafka' ? 'event' : 'job'} of this service was handled.</p> }}
        detail={{ title: ({ type, target }) => type ?? target, body: (letter) => <Letter key={letter.id} service={service} letter={letter} /> }}
      />
      {data?.more ? <p className="cl-muted">There are older ones. They appear here when these are gone.</p> : null}
    </>
  )
}
