import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { onlyOnce } from '../api/request'
import { approveReratingJob, getListReratingJobsQueryKey, ReratingState, useListReratingJobs, type ReratingJob, type ReratingJobPage } from '../generated/charging'
import { usePerson } from '../session/person'
import { ConfirmAction, DataTable, LinkButton, PageHeader, useAddress, useFormats, When, type Column } from '../ui'
import { RERATING_FAILURES, RERATING_STATES } from './words'

const EVERY_TWO_SECONDS = 2_000
const EVERY_HALF_MINUTE = 30_000
const COMING: ReratingState[] = [ReratingState.PLANNED, ReratingState.APPROVED, ReratingState.RUNNING]
const MILLIONTHS = 1_000_000

const isCompared = ({ charges, oldSum, newSum }: ReratingJob) => charges !== undefined && oldSum !== undefined && newSum !== undefined

const differenceOf = ({ oldSum = '0', newSum = '0' }: ReratingJob) => String((Math.round(Number(newSum) * MILLIONTHS) - Math.round(Number(oldSum) * MILLIONTHS)) / MILLIONTHS)

function useWritten() {
  const { count, price } = useFormats()
  return {
    about: ({ accountIds, offer }: ReratingJob) => (accountIds ? (accountIds.length === 1 ? '1 account' : `${count(accountIds.length)} accounts`) : `Everybody on ${offer ?? 'an offer'}`),
    difference: (job: ReratingJob) => (isCompared(job) ? `${Number(differenceOf(job)) > 0 ? '+' : ''}${price(differenceOf(job), job.currency)}` : null),
  }
}

function Approve({ job, onDone }: { job: ReratingJob; onDone: (said: string) => void }) {
  const client = useQueryClient()
  const { count } = useFormats()
  const { username, permissions } = usePerson()
  const { difference } = useWritten()
  const [once] = useState(() => onlyOnce())
  if (job.state !== 'COMPARED') return null
  if (job.dryRun) return <p>This was only a comparison. Nothing was changed and nothing can be approved.</p>
  if (job.requestedBy === username) return <p>You planned this yourself. Another person has to approve it.</p>
  if (!permissions.includes('usage.correct.approve')) return <p>It waits for the approval of finance.</p>
  return (
    <ConfirmAction
      action="Approve"
      object={`${count(job.charges ?? 0)} charges, ${difference(job) ?? ''}`}
      keep="Not now"
      effect="Every one of these charges is taken back and made again at the new price. Wallets, allowances and spending limits change with them. This cannot be undone."
      onConfirm={async () => {
        try {
          await approveReratingJob(job.id, once)
          onDone('The job was approved and starts now.')
        } finally {
          void client.invalidateQueries({ queryKey: getListReratingJobsQueryKey() })
        }
      }}
    />
  )
}

function OneJob({ job, onDone }: { job: ReratingJob; onDone: (said: string) => void }) {
  const { count, price } = useFormats()
  const { about, difference } = useWritten()
  const { charges, oldSum, newSum, unfundedUnits, currency } = job
  return (
    <>
      {job.failure ? <p className="cl-danger">{RERATING_FAILURES[job.failure]}</p> : null}
      <dl className="cl-facts cl-facts-words">
        {charges !== undefined && oldSum !== undefined && newSum !== undefined ? (
          <>
            <dt>Charges</dt>
            <dd>{count(charges)}</dd>
            <dt>Sum now</dt>
            <dd>{price(oldSum, currency)} without tax</dd>
            <dt>Sum at the new price</dt>
            <dd>{price(newSum, currency)} without tax</dd>
            <dt>Difference</dt>
            <dd>{difference(job)}</dd>
          </>
        ) : null}
        {Number(unfundedUnits ?? 0) > 0 ? (
          <>
            <dt>Not paid for</dt>
            <dd>Some usage is no longer paid for at the new price, because a wallet or a cap does not reach.</dd>
          </>
        ) : null}
        {job.doneCharges > 0 ? (
          <>
            <dt>Done so far</dt>
            <dd>
              {count(job.doneCharges)} charges, {price(job.doneOldSum, currency)} became {price(job.doneNewSum, currency)}
            </dd>
          </>
        ) : null}
        <dt>For</dt>
        <dd>{about(job)}</dd>
        <dt>New price from</dt>
        <dd>{job.newOffer ?? 'An offer that is not known any more'}</dd>
        <dt>Used</dt>
        <dd>
          <When at={job.from} /> to <When at={job.to} />
        </dd>
        <dt>Reason</dt>
        <dd>{job.reason}</dd>
        <dt>Planned by</dt>
        <dd>
          {job.requestedBy}, <When at={job.requestedAt} />
        </dd>
        {job.approvedBy && job.approvedAt ? (
          <>
            <dt>Approved by</dt>
            <dd>
              {job.approvedBy}, <When at={job.approvedAt} />
            </dd>
          </>
        ) : null}
        {job.finishedAt ? (
          <>
            <dt>Ended</dt>
            <dd>
              <When at={job.finishedAt} />
            </dd>
          </>
        ) : null}
      </dl>
      <Approve job={job} onDone={onDone} />
    </>
  )
}

export function ReratingPage() {
  const { params } = useAddress()
  const { permissions } = usePerson()
  const { about, difference } = useWritten()
  const [done, setDone] = useState('')
  const after = params.get('after')
  const { data, ...answer } = useListReratingJobs<ReratingJobPage, Error>(after ? { after } : {}, {
    query: { refetchInterval: ({ state }) => (state.data?.items.some((job) => COMING.includes(job.state)) ? EVERY_TWO_SECONDS : EVERY_HALF_MINUTE) },
  })
  const columns: Column<ReratingJob>[] = [
    { name: 'about', title: 'For', type: 'text', width: 220, value: about },
    {
      name: 'state',
      title: 'State',
      type: 'state',
      width: 190,
      value: ({ state }) => state,
      states: RERATING_STATES,
      note: ({ dryRun }) => (dryRun ? 'only a comparison' : undefined),
    },
    { name: 'offer', title: 'New price from', type: 'text', width: 200, value: ({ newOffer }) => newOffer },
    { name: 'reason', title: 'Reason', type: 'text', value: ({ reason }) => reason },
    { name: 'difference', title: 'Difference', type: 'text', width: 150, value: difference },
    { name: 'by', title: 'Planned by', type: 'text', width: 150, value: ({ requestedBy }) => requestedBy },
    { name: 'at', title: 'Planned', type: 'time', value: ({ requestedAt }) => requestedAt },
  ]
  return (
    <>
      <PageHeader title="Re-rating">
        <p className="cl-under-title">Usage that was charged at a wrong price is charged again at the right one.</p>
      </PageHeader>
      <p role="status" className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      {permissions.includes('usage.correct') ? (
        <div className="cl-form-end">
          <LinkButton primary to="/console/charging/rerating/new">
            New job
          </LinkButton>
        </div>
      ) : null}
      <DataTable
        name="rerating"
        label="Re-rating"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'Nothing was rated again yet', next: <p>A job compares first. Nothing changes until a second person approves it.</p> }}
        detail={{ title: (job) => `Rate again: ${about(job)}`, body: (job) => <OneJob job={job} onDone={setDone} /> }}
      />
    </>
  )
}
