import { Fragment, useState } from 'react'
import { ifStill, oncePerContent } from '../api/request'
import { StaysHere } from '../customers/fields'
import {
  changeNotificationTemplate,
  createNotificationTemplate,
  useListNotificationTemplates,
  usePreviewTemplate,
  type NotificationChannel,
  type NotificationPlaceholder,
  type NotificationTemplate,
  type NotificationTemplates,
  type NotificationText,
} from '../generated/commerce'
import { asFailure, Button, DataTable, FormField, FormPage, Input, PageHeader, useFormValue, type Column } from '../ui'
import { CHANNELS, LONGEST_TEXT, nameOf } from './words'

interface Given {
  template: NotificationTemplate
  all: NotificationTemplates
  readAgain: () => Promise<NotificationTemplates>
}

const COLUMNS: Column<NotificationTemplate>[] = [
  { name: 'message', title: 'Message', type: 'text', value: ({ type }) => nameOf(type) },
  { name: 'channel', title: 'Sent as', type: 'text', width: 90, value: ({ channel }) => CHANNELS[channel] },
  { name: 'when', title: 'Goes out', type: 'text', width: 200, value: ({ urgent }) => (urgent ? 'At once, at night too' : 'From 08:00 to 20:00') },
  { name: 'changed', title: 'Last change', type: 'time', value: ({ changedAt }) => changedAt },
]

function textOf({ subject, body }: Partial<NotificationText>): NotificationText {
  return { ...(subject === undefined ? {} : { subject }), body: body ?? '' }
}

function placeholdersOf({ template, all }: Given) {
  return all.types.find(({ type }) => type === template.type)?.placeholders ?? []
}

function TextFields({ channel, placeholders }: { channel: NotificationChannel; placeholders: NotificationPlaceholder[] }) {
  return (
    <>
      {channel === 'EMAIL' ? (
        <FormField name="subject" label="Subject">
          <Input />
        </FormField>
      ) : null}
      <FormField name="body" label="Text">
        <Input.TextArea autoSize={{ minRows: 5, maxRows: 16 }} count={{ show: true, max: LONGEST_TEXT[channel] }} />
      </FormField>
      <p>Filled in for each customer:</p>
      <dl className="cl-facts">
        {placeholders.map(({ name, sample }) => (
          <Fragment key={name}>
            <dt>{`{{${name}}}`}</dt>
            <dd>{sample}</dd>
          </Fragment>
        ))}
      </dl>
    </>
  )
}

function Preview({ id }: { id: string }) {
  const subject = useFormValue<string>(['subject'])
  const body = useFormValue<string>(['body'])
  const typed = textOf({ ...(subject === undefined ? {} : { subject }), ...(body === undefined ? {} : { body }) })
  const { mutate, data, error, isPending, variables } = usePreviewTemplate<Error>()
  const isOfThisText = variables?.data.subject === typed.subject && variables?.data.body === typed.body
  const failure = error && asFailure(error)
  return (
    <section aria-label="Preview">
      <Button
        loading={isPending}
        onClick={() => {
          mutate({ id, data: typed })
        }}
      >
        Show with sample values
      </Button>
      <div role="status">
        {data && isOfThisText ? (
          <>
            {data.subject ? <p className="cl-state-title cl-long-text">{data.subject}</p> : null}
            <p className="cl-long-text">{data.body}</p>
          </>
        ) : null}
        {failure && isOfThisText ? <p className="cl-danger">{[failure.message, ...(failure.faults ?? []).map(({ detail }) => detail)].join(' ')}</p> : null}
      </div>
    </section>
  )
}

function NewText({ channel, onDone, ...given }: Given & { channel: NotificationChannel; onDone: () => void }) {
  const { template, readAgain } = given
  const [once] = useState(oncePerContent)
  return (
    <FormPage<NotificationText>
      submit={`Use this ${CHANNELS[channel]}`}
      saved=""
      onSave={async (text) => {
        const wanted = { type: template.type, channel, ...textOf(text) }
        await createNotificationTemplate(wanted, once(wanted))
        await readAgain()
        onDone()
      }}
      beside={({ changed }) => (
        <>
          <Button onClick={onDone}>Cancel</Button>
          {changed ? <StaysHere /> : null}
        </>
      )}
    >
      <p>{template.urgent ? 'The SMS goes first, the email only without a phone number.' : 'The email goes first, the SMS only without an email address.'}</p>
      <TextFields channel={channel} placeholders={placeholdersOf(given)} />
    </FormPage>
  )
}

function OneText(given: Given) {
  const { template, all, readAgain } = given
  const [adding, setAdding] = useState(false)
  const other: NotificationChannel = template.channel === 'EMAIL' ? 'SMS' : 'EMAIL'
  const isMissing = !all.items.some(({ type, channel }) => type === template.type && channel === other)

  if (adding) {
    return (
      <NewText
        {...given}
        channel={other}
        onDone={() => {
          setAdding(false)
        }}
      />
    )
  }
  const add = isMissing ? (
    <Button
      onClick={() => {
        setAdding(true)
      }}
    >
      {`Write an ${CHANNELS[other]} too`}
    </Button>
  ) : null
  return (
    <FormPage<NotificationText>
      submit="Save text"
      saved="Saved. The next message uses it."
      initial={textOf(template)}
      onSave={async (text) => {
        await changeNotificationTemplate(template.id, textOf(text), ifStill(String(template.version)))
        await readAgain()
      }}
      onLoadNewer={async () => textOf((await readAgain()).items.find(({ id }) => id === template.id) ?? template)}
      beside={({ changed }) => (changed ? <StaysHere /> : add)}
    >
      <TextFields channel={template.channel} placeholders={placeholdersOf(given)} />
      <Preview id={template.id} />
    </FormPage>
  )
}

export function TemplatesPage() {
  const { data, ...answer } = useListNotificationTemplates<NotificationTemplates, Error>()
  const readAgain = async () => {
    const { data: newer } = await answer.refetch({ throwOnError: true })
    if (!newer) throw new Error('The texts could not be read again.')
    return newer
  }
  return (
    <>
      <PageHeader title="Message texts">
        <p className="cl-under-title">Messages that wait already keep the text they were made with.</p>
      </PageHeader>
      <DataTable
        name="message-texts"
        label="Message texts"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        empty={{ title: 'No text yet' }}
        detail={{
          title: ({ type, channel }) => `${nameOf(type)}, ${CHANNELS[channel]}`,
          body: (template) => (data ? <OneText key={template.id} template={template} all={data} readAgain={readAgain} /> : null),
        }}
      />
    </>
  )
}
