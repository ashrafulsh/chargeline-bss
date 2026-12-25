import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { FalloutCase, FalloutEntry, Order } from '../generated/commerce'
import { NADIA } from '../session/testing'
import { dueOf } from './words'

const API = '/api/commerce/v1'
const CASES = `${API}/fallout-cases`
const EMIL = { ...NADIA, id: 'emil', name: 'Emil Orders', permissions: ['order.read', 'order.create', 'order.fallout.resolve'] }

const ENTRY: FalloutEntry = {
  id: 'f-1',
  orderId: 'o-1',
  orderNumber: 'LK-O100012',
  taskId: 't-2',
  task: 'NETWORK_ACTIVATE',
  code: 'NET-409-NUMBER',
  compensation: false,
  state: 'OPEN',
  customer: 'Juno Abel',
  segment: 'CONSUMER',
  line: '+9995550199',
  attempts: 1,
  dueAt: '2027-01-16T13:00:00Z',
  openedAt: '2027-01-16T09:00:00Z',
}

const CASE: FalloutCase = {
  case: ENTRY,
  repairs: ['ROLL_BACK', 'CHANGE_NUMBER'],
  tries: [{ commandId: 't-2:1', answer: 'NET-409-NUMBER', at: '2027-01-16T09:00:00Z' }],
}

const ORDER: Order = {
  id: 'o-1',
  version: '5',
  state: 'IN_PROGRESS',
  number: 'LK-O100012',
  channel: 'STAFF',
  currency: 'EUR',
  account: { id: 'a-3', number: 'LK-100003', kind: 'POSTPAID', segment: 'CONSUMER', zone: 'Europe/Berlin', state: 'OPEN', nextCycleStart: '2027-02-01' },
  customer: { id: 'c-3', name: 'Juno Abel' },
  items: [
    {
      id: 'i-1',
      action: 'ADD',
      state: 'OPEN',
      offer: { offeringVersionId: 'v-35', code: 'LK-POST-35', kind: 'POSTPAID', name: 'Field 35' },
      number: '+9995550199',
      when: 'NOW',
    },
  ],
  tasks: [
    { id: 't-1', itemId: 'i-1', kind: 'CREATE_SUBSCRIPTION', state: 'DONE', dependsOn: [] },
    { id: 't-2', itemId: 'i-1', kind: 'NETWORK_ACTIVATE', state: 'FAILED', dependsOn: ['t-1'], attempts: 3 },
  ],
  cancellable: true,
  cases: [ENTRY],
  createdAt: '2027-01-16T08:58:00Z',
  submittedAt: '2027-01-16T08:59:00Z',
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

function open(address: string) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

const asked = (method: string) =>
  server.mock.calls
    .filter(([, options]) => options?.method === method)
    .map(([url, options]) => ({ url, body: options?.body === undefined ? undefined : (JSON.parse(options.body as string) as unknown) }))

const press = async (name: string) => userEvent.click(await screen.findByRole('button', { name }))

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, EMIL],
    [`GET ${CASES}`]: [200, { items: [ENTRY, { ...ENTRY, id: 'f-2', code: 'TECH-EXHAUSTED', orderNumber: 'LK-O100013', assignee: 'emil.orders', state: 'ASSIGNED' }] }],
    [`GET ${CASES}/f-1`]: [200, CASE],
    [`GET ${API}/orders/o-1`]: [200, ORDER],
    [`GET ${API}/numbers?state=AVAILABLE&limit=20`]: [200, { items: [{ id: 'n-7', number: '+9995550107', state: 'AVAILABLE' }] }],
  }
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

test('the queue says what is stuck, why and until when', async () => {
  open('/console/fallout')
  const row = within((await screen.findByRole('link', { name: 'LK-O100012' })).closest('[role=row]') as HTMLElement)
  expect(row.getByText('Number refused')).toBeTruthy()
  expect(row.getByText('Switch on')).toBeTruthy()
  expect(row.getByText('Juno Abel')).toBeTruthy()
  expect(row.getByText(/Too late|In time|Within the hour/)).toBeTruthy()
})

test('an empty queue is good news', async () => {
  answers[`GET ${CASES}`] = [200, { items: [] }]
  open('/console/fallout')
  expect(await screen.findByText('Nothing is stuck')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Try all again' })).toBeNull()
})

test('all cases of the page are tried again with one question', async () => {
  answers[`POST ${CASES}/bulk-retry`] = [200, { again: 1, left: ['f-1'] }]
  open('/console/fallout')
  await press('Try all again')
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Try all again' }))
  expect(await screen.findByText('1 tried again. 1 need another repair.')).toBeTruthy()
  expect(asked('POST')).toEqual([{ url: `${CASES}/bulk-retry`, body: { ids: ['f-1', 'f-2'] } }])
})

test('a case offers only its own repairs and changes the number', async () => {
  answers[`POST ${CASES}/f-1/repair`] = [200, { ...CASE, repairs: [], case: { ...ENTRY, state: 'RESOLVED', repair: 'CHANGE_NUMBER', resolvedAt: '2027-01-16T09:30:00Z' } }]
  open('/console/fallout/f-1')
  await press('Change number')
  expect(screen.getByRole('button', { name: 'Roll back' })).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Mark as done' })).toBeNull()
  const dialog = within(await screen.findByRole('dialog'))
  const confirm = () => dialog.getByRole<HTMLButtonElement>('button', { name: 'Change number' })
  await userEvent.type(dialog.getByLabelText('Reason, kept with the change'), 'Refused by the network')
  expect(confirm().disabled).toBe(true)
  await userEvent.click(dialog.getByRole('combobox', { name: 'Number' }))
  await userEvent.click(await screen.findByText('+9995550107', { selector: '.ant-select-item-option-content' }))
  await userEvent.click(confirm())
  expect(await screen.findByText(/The repair was taken/)).toBeTruthy()
  expect(await screen.findByText('Solved', { selector: '.cl-one-line' })).toBeTruthy()
  expect(asked('POST')).toEqual([
    { url: `${CASES}/f-1/repair`, body: { repair: 'CHANGE_NUMBER', reason: 'Refused by the network', msisdnId: 'n-7' } },
  ])
})

test('nobody marks a step as done without a proof', async () => {
  answers[`GET ${CASES}/f-1`] = [200, { ...CASE, case: { ...ENTRY, code: 'TECH-EXHAUSTED' }, repairs: ['RETRY', 'MARK_DONE'] }]
  open('/console/fallout/f-1')
  await press('Mark as done')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.type(dialog.getByLabelText('Reason, kept with the change'), 'Seen in the network')
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Mark as done' }).disabled).toBe(true)
  await userEvent.type(dialog.getByLabelText(/^Proof/), 'NOC-4471')
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Mark as done' }).disabled).toBe(false)
})

test('an agent reads a case and has no button', async () => {
  answers['GET /auth/me'] = [200, { ...EMIL, permissions: ['order.read'] }]
  open('/console/fallout/f-1')
  expect(await screen.findByRole('heading', { level: 1, name: 'Number refused: LK-O100012' })).toBeTruthy()
  expect(await screen.findByText('Sent 3 times')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Roll back' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Take this case' })).toBeNull()
})

test('a stuck order says why and can be cancelled', async () => {
  answers[`POST ${API}/orders/o-1/cancel`] = [202, { ...ORDER, version: '6', state: 'PENDING_CANCELLATION', cancellable: false, cases: [] }]
  open('/console/orders/o-1')
  expect((await screen.findByRole('link', { name: 'number refused' })).getAttribute('href')).toBe('/console/fallout/f-1')
  await press('Cancel order')
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel order' }))
  expect(await screen.findByText('Being cancelled')).toBeTruthy()
  await waitFor(() => {
    expect(screen.queryByRole('button', { name: 'Cancel order' })).toBeNull()
  })
})

test('the time that is left has three steps', () => {
  const due = Date.parse(ENTRY.dueAt)
  expect([dueOf(ENTRY, due + 1), dueOf(ENTRY, due - 1), dueOf(ENTRY, due - 3_600_000)]).toEqual(['LATE', 'SOON', 'IN_TIME'])
})
