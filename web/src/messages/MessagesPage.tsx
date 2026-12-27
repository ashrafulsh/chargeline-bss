import { Link, useParams } from 'react-router'
import { useListNotifications, useReadAccount, type Account, type Notification, type NotificationPage } from '../generated/commerce'
import { DataTable, PageHeader, useAddress, useFormats, When, type Column } from '../ui'
import { CHANNELS, nameOf, REASONS, STATES } from './words'

const COLUMNS: Column<Notification>[] = [
  { name: 'made', title: 'Made', type: 'time', value: ({ createdAt }) => createdAt },
  { name: 'message', title: 'Message', type: 'text', value: ({ type }) => nameOf(type) },
  { name: 'channel', title: 'Sent as', type: 'text', width: 90, value: ({ channel }) => CHANNELS[channel] },
  { name: 'state', title: 'State', type: 'state', width: 150, value: ({ state }) => state, states: STATES },
  { name: 'reason', title: 'Why not', type: 'text', width: 300, value: ({ reason }) => reason && REASONS[reason] },
]

function OneMessage({ preview, attempts, templateVersion, sendAfter, sentAt, reason }: Notification) {
  const { count } = useFormats()
  return (
    <dl className="cl-facts cl-facts-words">
      <dt>Begins with</dt>
      <dd>{preview ?? 'Not known'}</dd>
      {reason ? (
        <>
          <dt>Why not</dt>
          <dd>{REASONS[reason]}</dd>
        </>
      ) : null}
      {sendAfter ? (
        <>
          <dt>Goes out</dt>
          <dd>
            <When at={sendAfter} />
          </dd>
        </>
      ) : null}
      {sentAt ? (
        <>
          <dt>Sent</dt>
          <dd>
            <When at={sentAt} />
          </dd>
        </>
      ) : null}
      <dt>Tries</dt>
      <dd>{count(attempts)}</dd>
      <dt>Version of the text</dt>
      <dd>{count(templateVersion)}</dd>
    </dl>
  )
}

export function MessagesPage() {
  const { id = '' } = useParams()
  const after = useAddress().params.get('after')
  const { data: account } = useReadAccount<Account, Error>(id)
  const { data, ...answer } = useListNotifications<NotificationPage, Error>(id, after === null ? undefined : { after })
  return (
    <>
      <PageHeader title="Messages to the customer">
        {account ? (
          <p className="cl-under-title">
            <Link to={`/console/customers/${account.customerId}?tab=accounts&account=${account.id}`}>{account.number}</Link>
          </p>
        ) : null}
      </PageHeader>
      <DataTable
        name="messages"
        label="Messages"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'No message yet', next: <p>The customer hears about a new line, a limit that comes near and a plan that was not renewed.</p> }}
        detail={{ title: ({ type }) => nameOf(type), body: (row) => <OneMessage {...row} /> }}
      />
    </>
  )
}
