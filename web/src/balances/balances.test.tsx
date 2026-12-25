import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { BalanceChange, BalanceEntry, Balances, Bucket } from '../generated/charging'
import type { Customer, Order } from '../generated/commerce'
import { NADIA, OTTO } from '../session/testing'

const API = '/api/charging/v1'
const ASKER = { ...NADIA, permissions: ['customer.read', 'balance.read', 'balance.adjust.request'] }
const APPROVER = { ...OTTO, permissions: ['customer.read', 'balance.read', 'balance.adjust.request', 'balance.adjust.approve'] }

const CUSTOMER: Customer = {
  id: 'c-1',
  version: '1',
  kind: 'INDIVIDUAL',
  name: 'Tobias Wren',
  segment: 'CONSUMER',
  state: 'ACTIVE',
  createdAt: '2027-01-01T09:00:00Z',
  contacts: [],
  accounts: [
    {
      id: 'a-1',
      version: '1',
      customerId: 'c-1',
      number: 'LK-100004',
      kind: 'PREPAID',
      currency: 'EUR',
      zone: 'Europe/Berlin',
      cycleDay: 1,
      paymentTermsDays: 14,
      segment: 'CONSUMER',
      risk: 'LOW',
      state: 'OPEN',
      openedAt: '2027-01-01T09:00:00Z',
    },
  ],
}

const WALLET: Bucket = {
  id: 'b-w',
  kind: 'WALLET',
  unit: 'MONEY',
  granted: '17.000000',
  used: '12.000000',
  reserved: '0.000000',
  free: '5.000000',
  validFrom: '2027-01-01T00:00:00Z',
  validTo: '9999-01-01T00:00:00Z',
}

const DATA: Bucket = {
  id: 'b-d',
  kind: 'ALLOWANCE',
  unit: 'BYTE',
  subscriptionId: 's-1',
  line: '+9995550104',
  offer: 'Pocket 10',
  granted: '3221225472',
  used: '3179282432',
  reserved: '15728640',
  free: '26214400',
  validFrom: '2026-12-31T23:00:00Z',
  validTo: '2027-01-31T23:00:00Z',
}

const CREDIT: Bucket = { ...WALLET, id: 'b-c', kind: 'CREDIT', granted: '200.000000', used: '205.500000', free: '-5.500000', validTo: '2027-01-31T23:00:00Z' }

const FOUND: Balances = {
  accountId: 'a-1',
  kind: 'PREPAID',
  currency: 'EUR',
  periodStart: '2026-12-31T23:00:00Z',
  periodEnd: '2027-01-31T23:00:00Z',
  buckets: [WALLET, DATA],
}

const ENTRY: BalanceEntry = {
  id: 7,
  at: '2027-01-02T09:00:00Z',
  bucketId: 'b-w',
  bucketKind: 'WALLET',
  unit: 'MONEY',
  kind: 'TOPUP',
  granted: '17.000000',
  used: '0',
  reserved: '0',
  refType: 'PAYMENT',
  refId: 'p-1',
}

const CHANGE: BalanceChange = {
  id: 'r-1',
  accountId: 'a-1',
  customerId: 'c-1',
  bucketId: 'b-w',
  line: '+9995550104',
  offer: 'Pocket 10',
  bucketKind: 'WALLET',
  unit: 'MONEY',
  currency: 'EUR',
  amount: '1.000000',
  reasonCode: 'GOODWILL',
  note: 'Two days without data',
  state: 'PENDING',
  requestedBy: 'nadia.agent',
  requestedAt: '2027-01-16T09:00:00Z',
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

function open(address: string) {
  render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)
}

const asked = (method: string) =>
  server.mock.calls
    .filter(([, options]) => options?.method === method)
    .map(([url, options]) => ({ url, body: options?.body === undefined ? undefined : (JSON.parse(options.body as string) as unknown) }))

const press = async (name: string) => userEvent.click(await screen.findByRole('button', { name }))

async function choose(label: string, option: string) {
  await userEvent.click(screen.getByRole('combobox', { name: label }))
  await userEvent.click(await screen.findByTitle(option))
}

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, ASKER],
    'GET /api/commerce/v1/customers/c-1': [200, CUSTOMER],
    [`GET ${API}/accounts/a-1/balances`]: [200, FOUND],
    [`GET ${API}/accounts/a-1/balance-entries`]: [200, { items: [ENTRY] }],
    [`GET ${API}/balance-changes?state=PENDING`]: [200, { items: [CHANGE] }],
    [`POST ${API}/accounts/a-1/balance-changes`]: [202, CHANGE],
    [`POST ${API}/balance-changes/r-1/approve`]: [200, { ...CHANGE, state: 'APPROVED' }],
    [`POST ${API}/balance-changes/r-1/reject`]: [200, { ...CHANGE, state: 'REJECTED' }],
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
  vi.useRealTimers()
  cleanup()
  vi.unstubAllGlobals()
  server.mockReset()
})

const BALANCES = '/console/customers/c-1?tab=balances&account=a-1'

test('every balance says what is left, for whom and until when', async () => {
  open(BALANCES)
  const data = within(await screen.findByRole('region', { name: 'Data, Pocket 10' }))
  expect(data.getByText('25 MiB')).toBeTruthy()
  expect(data.getByText('left of 3 GiB')).toBeTruthy()
  expect(data.getByText('15 MiB')).toBeTruthy()
  expect(data.getByText(/Only for \+9995550104/)).toBeTruthy()
  expect(data.getByText(/Feb 1, 2027, 12:00 AM/)).toBeTruthy()
  const wallet = within(screen.getByRole('region', { name: 'Wallet' }))
  expect(wallet.getByText(/5\.00/)).toBeTruthy()
  expect(wallet.getByText(/It has no end/)).toBeTruthy()
  expect(await screen.findByText('Top-up')).toBeTruthy()
  expect(screen.getByText(/^\+EUR.17\.00$/)).toBeTruthy()
})

test('money comes first, whatever the order of the answer', async () => {
  answers[`GET ${API}/accounts/a-1/balances`] = [200, { ...FOUND, buckets: [{ ...DATA, id: 'b-m', unit: 'MESSAGE' }, DATA, WALLET] }]
  open(BALANCES)
  await screen.findByRole('region', { name: 'Wallet' })
  expect(screen.getAllByRole('heading', { level: 3 }).map(({ textContent }) => textContent)).toEqual(['Wallet', 'Data, Pocket 10', 'Messages, Pocket 10'])
})

test('a limit that was passed is not shown as something left', async () => {
  answers[`GET ${API}/accounts/a-1/balances`] = [200, { ...FOUND, kind: 'POSTPAID', buckets: [CREDIT] }]
  open(BALANCES)
  const credit = within(await screen.findByRole('region', { name: 'Credit for usage' }))
  expect(credit.getByText(/^EUR.5\.50$/)).toBeTruthy()
  expect(credit.getByText('over the limit')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Change balance' })).toBeNull()
})

test('a change is asked for with an amount, a reason and a note', async () => {
  open(BALANCES)
  await press('Change balance')
  const dialog = within(await screen.findByRole('dialog'))
  const send = dialog.getByRole<HTMLButtonElement>('button', { name: 'Change balance' })
  await userEvent.type(dialog.getByLabelText('Amount'), '1.001')
  await choose('Reason', 'Goodwill')
  await userEvent.type(dialog.getByLabelText('Note for the person who approves'), ' Two days without data ')
  expect(send.disabled).toBe(true)
  await userEvent.clear(dialog.getByLabelText('Amount'))
  await userEvent.type(dialog.getByLabelText('Amount'), '1.00')
  expect(send.disabled).toBe(false)
  await userEvent.click(send)
  expect(await screen.findByText('The change waits for the approval of another person.')).toBeTruthy()
  expect(asked('POST')).toEqual([
    { url: `${API}/accounts/a-1/balance-changes`, body: { bucketId: 'b-w', amount: '1.00', reasonCode: 'GOODWILL', note: 'Two days without data' } },
  ])
})

test('nobody takes away more than what is left', async () => {
  open(BALANCES)
  await press('Change balance')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.click(dialog.getByRole('radio', { name: /Take away/ }))
  await userEvent.type(dialog.getByLabelText('Amount'), '5.01')
  await choose('Reason', 'Goodwill')
  await userEvent.type(dialog.getByLabelText('Note for the person who approves'), 'Too much')
  expect(dialog.getByText(/can be taken away/)).toBeTruthy()
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Change balance' }).disabled).toBe(true)
})

test('who may not read balances has no such tab', async () => {
  answers['GET /auth/me'] = [200, { ...ASKER, permissions: ['customer.read'] }]
  open(BALANCES)
  expect(await screen.findByRole('link', { name: 'Accounts' })).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Balances' })).toBeNull()
  expect(server.mock.calls.some(([url]) => (url as string).startsWith(API))).toBe(false)
})

test('another person approves a change and sees why it was asked for', async () => {
  answers['GET /auth/me'] = [200, APPROVER]
  open('/console/approvals')
  await userEvent.click(await screen.findByText(/^\+EUR.1\.00$/))
  expect(await screen.findByText('Two days without data')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Open the balances' }).getAttribute('href')).toBe(BALANCES)
  await press('Approve')
  const dialog = (await screen.findAllByRole('dialog')).at(-1) as HTMLElement
  await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))
  await waitFor(() => {
    expect(asked('POST')).toEqual([{ url: `${API}/balance-changes/r-1/approve`, body: undefined }])
  })
  expect(await screen.findByText('The change was approved.')).toBeTruthy()
})

test('a decision closes the request and leaves no button behind', async () => {
  answers['GET /auth/me'] = [200, APPROVER]
  open('/console/approvals')
  await userEvent.click(await screen.findByText(/^\+EUR.1\.00$/))
  expect(await screen.findByText('Pocket 10')).toBeTruthy()
  expect(screen.getByText('+9995550104')).toBeTruthy()
  await press('Approve')
  answers[`GET ${API}/balance-changes?state=PENDING`] = [200, { items: [] }]
  const dialog = (await screen.findAllByRole('dialog')).at(-1) as HTMLElement
  await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))
  expect(await screen.findByText('Nothing waits for approval')).toBeTruthy()
  await waitFor(() => {
    expect(screen.queryByRole('button', { name: 'Reject' })).toBeNull()
  })
})

test('an amount never moves on to another balance', async () => {
  const other = { ...DATA, id: 'b-e', offer: 'Extra 5 GiB' }
  answers[`GET ${API}/accounts/a-1/balances`] = [200, { ...FOUND, buckets: [DATA, other] }]
  open(BALANCES)
  await press('Change balance')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.type(dialog.getByLabelText('Amount'), '1')
  await choose('Reason', 'Goodwill')
  await userEvent.type(dialog.getByLabelText('Note for the person who approves'), 'Slow data')
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Change balance' }).disabled).toBe(false)
  answers[`GET ${API}/accounts/a-1/balances`] = [200, { ...FOUND, buckets: [other] }]
  vi.setSystemTime(Date.now() + 60_000)
  window.dispatchEvent(new Event('visibilitychange'))
  expect(await dialog.findByText(/This balance has ended/)).toBeTruthy()
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Change balance' }).disabled).toBe(true)
})

test('nobody decides about an own request', async () => {
  answers['GET /auth/me'] = [200, { ...APPROVER, username: 'nadia.agent' }]
  open('/console/approvals')
  await userEvent.click(await screen.findByText(/^\+EUR.1\.00$/))
  expect(await screen.findByText(/You asked for this change yourself/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull()
})

const ORDER: Order = {
  id: 'o-1',
  version: '2',
  state: 'DRAFT',
  channel: 'STAFF',
  currency: 'EUR',
  account: { id: 'a-1', number: 'LK-100004', kind: 'PREPAID', segment: 'CONSUMER', zone: 'Europe/Berlin', state: 'OPEN', nextCycleStart: '2027-02-01' },
  customer: { id: 'c-1', name: 'Tobias Wren' },
  items: [
    {
      id: 'i-1',
      state: 'DRAFT',
      action: 'ADD',
      offer: { offeringVersionId: 'v-5', code: 'LK-ADD-5G', kind: 'ADDON', name: 'Extra 5 GiB' },
      subscriptionId: 's-1',
      line: '+9995550104',
      when: 'NOW',
    },
  ],
  price: {
    rows: [{ itemId: 'i-1', from: '2027-01-16', now: { net: '4.99', gross: '5.99' }, monthly: { net: '0.00', gross: '0.00' } }],
    now: { net: '4.99', gross: '5.99' },
    monthly: { net: '0.00', gross: '0.00' },
  },
  tasks: [],
  cancellable: false,
  createdAt: '2027-01-16T08:58:00Z',
}

test('the wallet stands beside the price and says when it is too small', async () => {
  answers['GET /auth/me'] = [200, { ...ASKER, permissions: ['order.read', 'order.create', 'balance.read'] }]
  answers['GET /api/commerce/v1/orders/o-1'] = [200, ORDER]
  open('/console/orders/o-1')
  const note = within(await screen.findByRole('note', { name: 'Wallet' }))
  expect(note.getByText(/^EUR.5\.00$/)).toBeTruthy()
  expect(note.getByText(/too little for the price now/)).toBeTruthy()
})

test('a wallet that is large enough gives no warning', async () => {
  answers['GET /auth/me'] = [200, { ...ASKER, permissions: ['order.read', 'order.create', 'balance.read'] }]
  answers['GET /api/commerce/v1/orders/o-1'] = [200, ORDER]
  answers[`GET ${API}/accounts/a-1/balances`] = [200, { ...FOUND, buckets: [{ ...WALLET, free: '5.990000' }] }]
  open('/console/orders/o-1')
  expect(await screen.findByRole('note', { name: 'Wallet' })).toBeTruthy()
  expect(screen.queryByText(/too little/)).toBeNull()
})

test('an order that the wallet could not pay says so at its step', async () => {
  answers['GET /auth/me'] = [200, { ...ASKER, permissions: ['order.read'] }]
  answers['GET /api/commerce/v1/orders/o-1'] = [
    200,
    {
      ...ORDER,
      state: 'FAILED',
      number: 'LK-O100020',
      tasks: [{ id: 't-1', itemId: 'i-1', kind: 'COLLECT_PREPAID', state: 'COMPENSATED', undo: 'DONE', note: 'wallet.insufficient', dependsOn: [] }],
    },
  ]
  open('/console/orders/o-1')
  expect(await screen.findByText('The wallet has too little. Add money and order again.')).toBeTruthy()
})
