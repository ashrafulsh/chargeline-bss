import { useQueryClient } from '@tanstack/react-query'
import { getListNoticesQueryKey, postNotice, useListNotices, type NewNotice, type Notice } from '../generated/commerce'
import { DataTable, FormField, FormPage, IdText, Input, PageHeader, StatusTag, When, type Column, type StateMap } from '../ui'

const MAX_CHARACTERS = 280
const WHILE_PENDING = 1000

const STATES: StateMap = {
  delivered: { word: 'delivered', tone: 'good' },
  pending: { word: 'pending', tone: 'waiting' },
}

const COLUMNS: Column<Notice>[] = [
  { name: 'body', title: 'Notice', type: 'text', value: (notice) => notice.body },
  { name: 'createdAt', title: 'Posted', type: 'time', value: (notice) => notice.createdAt },
  { name: 'state', title: 'State', type: 'state', value: stateOf, states: STATES },
]

function stateOf(notice: Notice) {
  return notice.delivered ? 'delivered' : 'pending'
}

function checkBody(value: unknown) {
  const body = typeof value === 'string' ? value : ''
  const characters = Array.from(body).length
  if (!body.trim()) return 'Write the notice first.'
  if (characters > MAX_CHARACTERS) return `Use at most ${String(MAX_CHARACTERS)} characters, this has ${String(characters)}.`
  return undefined
}

function NoticeForm() {
  const client = useQueryClient()
  async function post(notice: NewNotice) {
    await postNotice(notice)
    await client.invalidateQueries({ queryKey: getListNoticesQueryKey() })
  }
  return (
    <FormPage<NewNotice>
      submit="Post notice"
      saved="Notice posted."
      failureTitle="The notice is not confirmed. Check the list before you post it again."
      clearAfterSave
      onSave={post}
    >
      <FormField name="body" label="Notice" check={checkBody}>
        <Input.TextArea rows={2} count={{ show: true, max: MAX_CHARACTERS, strategy: (text) => Array.from(text).length }} />
      </FormField>
    </FormPage>
  )
}

function NoticeDetail({ notice }: { notice: Notice }) {
  return (
    <>
      <p className="cl-long-text" dir="auto">
        {notice.body}
      </p>
      <p>
        <StatusTag state={stateOf(notice)} states={STATES} />
      </p>
      <p>
        Posted <When at={notice.createdAt} />
      </p>
      <p>
        Number <IdText id={notice.id} />
      </p>
    </>
  )
}

export function NoticesPage() {
  const answer = useListNotices<Notice[], Error>({
    query: {
      refetchInterval: ({ state }) => (state.data?.some((notice) => !notice.delivered) ? WHILE_PENDING : false),
    },
  })
  return (
    <>
      <PageHeader title="Service notices" />
      <NoticeForm />
      <DataTable
        name="notices"
        label="Notices"
        answer={answer}
        columns={COLUMNS}
        rowId={(notice) => notice.id}
        empty={{ title: 'No notices yet', next: <p>Write the first one above. It goes out as soon as it is posted.</p> }}
        detail={{ title: () => 'Notice', body: (notice) => <NoticeDetail notice={notice} /> }}
      />
    </>
  )
}
