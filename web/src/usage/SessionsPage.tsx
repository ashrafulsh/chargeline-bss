import { Fragment } from 'react'
import { Link, useParams } from 'react-router'
import { useReadAccount, type Account } from '../generated/commerce'
import {
  useListSessions,
  useReadSession,
  type ListSessionsParams,
  type Session,
  type SessionCall,
  type SessionDetail,
  type SessionGrant,
  type SessionNotice,
  type SessionPage,
  type SessionState,
} from '../generated/charging'
import { asFailure, DataTable, FilterBar, PageHeader, StateView, useAddress, useFormats, When, type Column, type Filter } from '../ui'
import { ABORT_REASONS, ANOMALIES, CALLS, groupName, measureOfGroup, NEVER_ENDED, NOTICE_REASONS, NOTICE_STATES, RESULTS, SESSION_STATES } from './words'

const EVERY_FIVE_SECONDS = 5_000

const FILTERS: Filter[] = [
  { type: 'choice', name: 'state', label: 'State', options: Object.entries(SESSION_STATES).map(([value, { word }]) => ({ value, label: word })) },
]

const whileItRuns = (session: Session | undefined) => (session?.state === 'OPEN' ? EVERY_FIVE_SECONDS : false)

function useWords() {
  const { about, price } = useFormats()
  return {
    used: ({ usage }: Session) => usage.map(({ ratingGroup, used }) => `${groupName(ratingGroup)} ${about(used, measureOfGroup(ratingGroup))}`).join(', '),
    cost: ({ usage, currency }: Session) =>
      usage
        .filter(({ cost }) => Number(cost) !== 0)
        .map(({ cost }) => price(cost, currency))
        .join(' + '),
    granted: ({ ratingGroup, result, granted, last }: SessionGrant) =>
      granted === undefined
        ? RESULTS[result] || 'nothing was asked for'
        : `${about(granted, measureOfGroup(ratingGroup))}${last ? ', the last that is left' : ''}`,
  }
}

function Calls({ calls }: { calls: SessionCall[] }) {
  const { granted } = useWords()
  return (
    <table className="cl-bill cl-calls" aria-label="Calls of the network">
      <thead>
        <tr>
          <th scope="col">Call</th>
          <th scope="col">Granted</th>
        </tr>
      </thead>
      <tbody>
        {calls.map(({ sequence, kind, at, grants }) => (
          <tr key={`${String(sequence)} ${kind}`}>
            <td>
              <div className="cl-bill-item">
                <span className="cl-bill-title">
                  {sequence}. {CALLS[kind]}
                </span>
                <span className="cl-muted">
                  <When at={at} plain />
                </span>
              </div>
            </td>
            <td>
              {kind === 'RELEASE'
                ? '–'
                : grants.map((grant) => (
                    <div key={grant.ratingGroup}>
                      {grants.length > 1 ? `${groupName(grant.ratingGroup)}: ` : ''}
                      {granted(grant)}
                    </div>
                  ))}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function Notices({ notices }: { notices: SessionNotice[] }) {
  const { count } = useFormats()
  return (
    <table className="cl-bill cl-calls" aria-label="Notices to the network">
      <thead>
        <tr>
          <th scope="col">Told to the network</th>
          <th scope="col">Result</th>
        </tr>
      </thead>
      <tbody>
        {notices.map(({ askedAt, reason, state, tries, lastStatus }) => (
          <tr key={`${askedAt} ${reason}`}>
            <td>
              <div className="cl-bill-item">
                <span className="cl-bill-title">{NOTICE_REASONS[reason]}</span>
                <span className="cl-muted">
                  <When at={askedAt} plain />
                </span>
              </div>
            </td>
            <td>
              <div className="cl-bill-item">
                <span>{NOTICE_STATES[state]}</span>
                {tries > 0 ? (
                  <span className="cl-muted">
                    {tries === 1 ? '1 try' : `${count(tries)} tries`}
                    {lastStatus === undefined ? '' : `, last answer ${String(lastStatus)}`}
                  </span>
                ) : null}
              </div>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function OneSession({ row }: { row: Session }) {
  const { used, cost } = useWords()
  const { data, error, refetch } = useReadSession<SessionDetail, Error>(row.id, { query: { refetchInterval: ({ state }) => whileItRuns(state.data?.session) } })
  const session = data?.session ?? row
  const why = session.state === 'EXPIRED' ? NEVER_ENDED : session.abortReason && ABORT_REASONS[session.abortReason]
  return (
    <>
      <dl className="cl-facts cl-facts-words">
        <dt>Used</dt>
        <dd>{used(session) || 'Nothing yet'}</dd>
        <dt>Cost with tax</dt>
        <dd>{cost(session) || 'Nothing beyond the allowance'}</dd>
        <dt>Started</dt>
        <dd>
          <When at={session.openedAt} />
        </dd>
        <dt>Last report</dt>
        <dd>
          <When at={session.lastRequestAt} />
        </dd>
        {session.closedAt ? (
          <>
            <dt>Ended</dt>
            <dd>
              <When at={session.closedAt} />
            </dd>
          </>
        ) : null}
        {session.expiresAt ? (
          <>
            <dt>Ends by itself</dt>
            <dd>
              <When at={session.expiresAt} />
            </dd>
          </>
        ) : null}
        {why ? (
          <>
            <dt>Why it ended</dt>
            <dd>{why}</dd>
          </>
        ) : null}
        {session.chargingId ? (
          <>
            <dt>Charging id</dt>
            <dd className="cl-figures">{session.chargingId}</dd>
          </>
        ) : null}
        {session.anomalies.map((kind) => (
          <Fragment key={kind}>
            <dt>Unusual</dt>
            <dd>{ANOMALIES[kind]}</dd>
          </Fragment>
        ))}
      </dl>
      {data && data.notices.length > 0 ? <Notices notices={data.notices} /> : null}
      {data ? (
        data.calls.length > 0 ? (
          <Calls calls={data.calls} />
        ) : (
          <p className="cl-muted">The single calls are kept for seven days.</p>
        )
      ) : error ? (
        <StateView kind="error" title="The calls could not be loaded" failure={asFailure(error)} onRetry={refetch} />
      ) : (
        <StateView kind="loading" label="Loading the calls" />
      )}
    </>
  )
}

function Sessions({ account }: { account: string }) {
  const { params } = useAddress()
  const { used, cost } = useWords()
  const { count } = useFormats()
  const state = params.get('state') as SessionState | null
  const after = params.get('after')
  const wanted: ListSessionsParams = { accountId: account, ...(state ? { state } : {}), ...(after ? { after } : {}) }
  const { data, ...answer } = useListSessions<SessionPage, Error>(wanted, { query: { refetchInterval: EVERY_FIVE_SECONDS } })
  const columns: Column<Session>[] = [
    { name: 'started', title: 'Started', type: 'time', value: ({ openedAt }) => openedAt },
    { name: 'line', title: 'Line', type: 'text', width: 150, value: ({ line }) => line },
    { name: 'used', title: 'Used', type: 'text', value: used },
    { name: 'cost', title: 'Cost with tax', type: 'text', width: 130, value: cost },
    {
      name: 'state',
      title: 'State',
      type: 'state',
      width: 200,
      value: ({ state }) => state,
      states: SESSION_STATES,
      note: ({ anomalies }) => (anomalies.length > 0 ? `${count(anomalies.length)} unusual` : undefined),
    },
    { name: 'last', title: 'Last report', type: 'time', optional: true, value: ({ lastRequestAt }) => lastRequestAt },
  ]
  return (
    <>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="sessions"
        label="Sessions"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing was used yet', next: <p>A session appears here as soon as the network asks for data, a call or a message.</p> }}
        detail={{
          title: ({ line }) => (line ? `Session of ${line}` : 'Session'),
          body: (row) => <OneSession row={row} />,
        }}
      />
    </>
  )
}

export function SessionsPage() {
  const { id = '' } = useParams()
  const { data } = useReadAccount<Account, Error>(id)
  return (
    <>
      <PageHeader title="Use of the network">
        {data ? (
          <p className="cl-under-title">
            <Link to={`/console/customers/${data.customerId}?tab=balances&account=${data.id}`}>{data.number}</Link>
          </p>
        ) : null}
      </PageHeader>
      <Sessions account={id} />
    </>
  )
}
