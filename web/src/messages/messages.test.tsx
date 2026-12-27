import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Notification, NotificationTemplate, NotificationTemplates } from '../generated/commerce'
import { ADA, AMIR } from '../session/testing'

const MESSAGES = 'GET /api/commerce/v1/accounts/a-1/notifications'
const TEXTS = '/api/commerce/v1/notification-templates'
const WRITER = { ...ADA, permissions: ['template.manage'] }

const SENT: Notification = {
  id: 'n-1',
  type: 'cap-80',
  channel: 'SMS',
  state: 'SENT',
  preview: 'Larkfield Mobile: you have spent 40.00 EUR on roaming.',
  attempts: 1,
  templateVersion: 3,
  createdAt: '2027-01-05T10:00:00Z',
  sentAt: '2027-01-05T10:00:02Z',
}

const LOST: Notification = { ...SENT, id: 'n-2', type: 'not-named-yet', channel: 'EMAIL', state: 'FAILED', reason: 'PROVIDER_AWAY', attempts: 6 }

const EMAIL: NotificationTemplate = {
  id: 't-1',
  version: 2,
  type: 'line-active',
  channel: 'EMAIL',
  language: 'en',
  subject: 'Your line is active',
  body: 'Hello {{customer}}',
  urgent: false,
  changedAt: '2027-01-05T10:00:00Z',
}

const ALL: NotificationTemplates = {
  items: [EMAIL],
  types: [{ type: 'line-active', urgent: false, placeholders: [{ name: 'customer', sample: 'Ilse Marquardt' }] }],
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

const open = (address: string) => render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)

function sent(method: string) {
  return server.mock.calls
    .filter(([, options]) => options?.method === method)
    .map(([url, options]) => ({ url, body: JSON.parse(options?.body as string) as unknown, tag: new Headers(options?.headers).get('If-Match') }))
}

beforeEach(() => {
  answers = { 'GET /auth/me': [200, AMIR], [MESSAGES]: [200, { items: [SENT, LOST] }], [`GET ${TEXTS}`]: [200, ALL] }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': 'application/json' } }))
  })
  vi.stubGlobal('fetch', server)
  const ask = globalThis.matchMedia
  vi.stubGlobal('matchMedia', (media: string) => ({ ...ask(media), matches: true }))
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  server.mockReset()
})

test('the list says what was sent and why something was not', async () => {
  open('/console/accounts/a-1/notifications')
  expect(await screen.findByText('A spending cap is near')).toBeTruthy()
  expect(screen.getByText('Sent')).toBeTruthy()
  expect(screen.getByText('not-named-yet')).toBeTruthy()
  expect(screen.getByText('Not delivered')).toBeTruthy()
  expect(screen.getByText('The provider did not answer six times.')).toBeTruthy()
})

test('one message shows how it begins, never an address', async () => {
  open('/console/accounts/a-1/notifications?open=n-1')
  const drawer = await screen.findByRole('dialog')
  expect(within(drawer).getByText(/you have spent 40\.00 EUR/)).toBeTruthy()
})

test('an account without messages says so', async () => {
  answers[MESSAGES] = [200, { items: [] }]
  open('/console/accounts/a-1/notifications')
  expect(await screen.findByText('No message yet')).toBeTruthy()
})

test('who may not read customers gets no messages, and who may not write texts gets no texts', async () => {
  answers['GET /auth/me'] = [200, WRITER]
  open('/console/accounts/a-1/notifications')
  expect(await screen.findByText('You may not open this page')).toBeTruthy()
  cleanup()
  answers['GET /auth/me'] = [200, AMIR]
  open('/console/settings/templates')
  expect(await screen.findByText('You may not open this page')).toBeTruthy()
  expect(server.mock.calls.some(([url]) => url === TEXTS)).toBe(false)
})

test('a text is shown with sample values and saved with its version', async () => {
  answers['GET /auth/me'] = [200, WRITER]
  answers[`POST ${TEXTS}/t-1/preview`] = [200, { subject: 'Your line is active', body: 'Dear Ilse Marquardt' }]
  answers[`PUT ${TEXTS}/t-1`] = [200, { ...EMAIL, version: 3, body: 'Dear {{customer}}' }]
  open('/console/settings/templates?open=t-1')
  const drawer = await screen.findByRole('dialog')
  const body = within(drawer).getByLabelText('Text')
  await userEvent.clear(body)
  await userEvent.type(body, 'Dear {{{{customer}}')
  await userEvent.click(within(drawer).getByRole('button', { name: 'Show with sample values' }))
  expect(await within(drawer).findByText('Dear Ilse Marquardt')).toBeTruthy()
  expect(sent('POST')).toEqual([{ url: `${TEXTS}/t-1/preview`, body: { subject: 'Your line is active', body: 'Dear {{customer}}' }, tag: null }])
  await userEvent.type(body, '!')
  expect(within(drawer).queryByText('Dear Ilse Marquardt')).toBeNull()

  await userEvent.click(within(drawer).getByRole('button', { name: 'Save text' }))
  expect(await within(drawer).findByText('Saved. The next message uses it.')).toBeTruthy()
  expect(sent('PUT')).toEqual([{ url: `${TEXTS}/t-1`, body: { subject: 'Your line is active', body: 'Dear {{customer}}!' }, tag: '"2"' }])
}, 20_000)

test('an unknown placeholder is named at the text', async () => {
  answers['GET /auth/me'] = [200, WRITER]
  const detail = 'There is no value {{name}} for this message.'
  const refused = { status: 422, detail: 'The text cannot be used.', errors: [{ code: 'placeholder.unknown', pointer: '/body', detail }] }
  answers[`PUT ${TEXTS}/t-1`] = [422, refused]
  answers[`POST ${TEXTS}/t-1/preview`] = [422, refused]
  open('/console/settings/templates?open=t-1')
  const drawer = await screen.findByRole('dialog')
  await userEvent.click(within(drawer).getByRole('button', { name: 'Show with sample values' }))
  expect(await within(drawer).findByText(`The text cannot be used. ${detail}`)).toBeTruthy()
  await userEvent.click(within(drawer).getByRole('button', { name: 'Save text' }))
  expect(await within(drawer).findByText(detail)).toBeTruthy()
}, 20_000)

test('a message without an SMS gets one', async () => {
  answers['GET /auth/me'] = [200, WRITER]
  answers[`POST ${TEXTS}`] = [201, { ...EMAIL, id: 't-2', channel: 'SMS' }]
  open('/console/settings/templates?open=t-1')
  const drawer = await screen.findByRole('dialog')
  await userEvent.click(within(drawer).getByRole('button', { name: 'Write an SMS too' }))
  expect(within(drawer).queryByLabelText('Subject')).toBeNull()
  await userEvent.type(within(drawer).getByLabelText('Text'), 'Your line is active.')
  answers[`GET ${TEXTS}`] = [200, { ...ALL, items: [EMAIL, { ...EMAIL, id: 't-2', channel: 'SMS', body: 'Your line is active.' }] }]
  await userEvent.click(within(drawer).getByRole('button', { name: 'Use this SMS' }))
  await waitFor(() => {
    expect(within(drawer).getByLabelText('Subject')).toBeTruthy()
  })
  expect(sent('POST')).toEqual([{ url: TEXTS, body: { type: 'line-active', channel: 'SMS', body: 'Your line is active.' }, tag: null }])
  expect(within(drawer).queryByRole('button', { name: 'Write an SMS too' })).toBeNull()
}, 20_000)
