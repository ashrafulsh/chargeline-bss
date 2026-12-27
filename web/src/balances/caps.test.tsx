import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Balances, Cap, Caps } from '../generated/charging'
import type { Customer } from '../generated/commerce'
import { NADIA } from '../session/testing'

const API = '/api/charging/v1/accounts/a-1'
const AGENT = { ...NADIA, permissions: ['customer.read', 'balance.read', 'cap.lift'] }

const CUSTOMER: Customer = {
  id: 'c-1',
  version: '1',
  kind: 'INDIVIDUAL',
  name: 'Ilse Marquardt',
  segment: 'CONSUMER',
  state: 'ACTIVE',
  createdAt: '2027-01-01T09:00:00Z',
  contacts: [],
  accounts: [
    {
      id: 'a-1',
      version: '1',
      customerId: 'c-1',
      number: 'LK-100003',
      kind: 'POSTPAID',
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

const BALANCES: Balances = {
  accountId: 'a-1',
  kind: 'POSTPAID',
  currency: 'EUR',
  periodStart: '2026-12-31T23:00:00Z',
  periodEnd: '2027-01-31T23:00:00Z',
  buckets: [],
}

const ROAMING: Cap = {
  code: 'ROAMING',
  ratingGroups: [20],
  limit: '50.000000',
  used: '40.000000',
  reserved: '0.200000',
  extraNoticeAmount: '100.000000',
  validFrom: '2026-12-31T23:00:00Z',
  validTo: '2027-01-31T23:00:00Z',
  prices: [{ ratingGroup: 20, unit: 'BYTE', stepUnits: 102_400, net: '0.002', gross: '0.0024' }],
}

const FOUND: Caps = { accountId: 'a-1', currency: 'EUR', caps: [ROAMING] }
const LIFTED: Caps = { ...FOUND, caps: [{ ...ROAMING, liftedAt: '2027-01-05T10:00:00Z' }] }

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

const open = () => render(<App router={createMemoryRouter(routes, { initialEntries: ['/console/customers/c-1?tab=balances&account=a-1'] })} />)

const panel = async () => within(await screen.findByRole('region', { name: 'Roaming cap' }))

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, AGENT],
    'GET /api/commerce/v1/customers/c-1': [200, CUSTOMER],
    [`GET ${API}/balances`]: [200, BALANCES],
    [`GET ${API}/balance-entries`]: [200, { items: [] }],
    [`GET ${API}/caps`]: [200, FOUND],
    [`POST ${API}/caps/ROAMING/lift`]: [200, LIFTED],
  }
  server.mockImplementation((url, options) => {
    const asked = `${options?.method ?? 'GET'} ${url as string}`
    const [status, content] = answers[asked] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    if (asked.startsWith('POST') && status === 200) answers[`GET ${API}/caps`] = [200, LIFTED]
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

test('a cap says what is spent, the limit and until when', async () => {
  open()
  const cap = await panel()
  expect(cap.getByText(/^EUR.40\.00$/)).toBeTruthy()
  expect(cap.getByText(/spent of EUR.50\.00/)).toBeTruthy()
  expect(cap.getByText('Usage stops when the cap is reached.')).toBeTruthy()
  expect(cap.getByText(/Roaming data, all lines of the account, without tax/)).toBeTruthy()
})

test('the lift says the price and that it ends with the period, then the cap shows it', async () => {
  open()
  await userEvent.click((await panel()).getByRole('button', { name: 'Lift the cap' }))
  const dialog = within(await screen.findByRole('dialog'))
  expect(dialog.getByText(/EUR.0\.002 for each 100 KiB, EUR.0\.0024 with tax/)).toBeTruthy()
  expect(dialog.getByText(/The lift ends with the period/)).toBeTruthy()
  expect(dialog.getByText(/A notice follows at EUR.100\.00/)).toBeTruthy()
  await userEvent.click(dialog.getByRole('button', { name: 'Lift the cap' }))
  expect(await (await panel()).findByText(/Lifted on/)).toBeTruthy()
  const sent = server.mock.calls.filter(([, options]) => options?.method === 'POST')
  expect(sent).toHaveLength(1)
  expect(sent[0]?.[1]?.body).toBe('{"textVersion":"roaming-cap-1"}')
  expect((await panel()).queryByRole('button', { name: 'Lift the cap' })).toBeNull()
})

test('a refused lift says why and keeps the cap', async () => {
  answers[`POST ${API}/caps/ROAMING/lift`] = [409, { status: 409, detail: 'The words that were agreed to have changed. Read the new ones first.' }]
  open()
  await userEvent.click((await panel()).getByRole('button', { name: 'Lift the cap' }))
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.click(dialog.getByRole('button', { name: 'Lift the cap' }))
  expect((await dialog.findByRole('alert')).textContent).toContain('have changed')
})

test('a full cap says that usage has stopped', async () => {
  answers[`GET ${API}/caps`] = [200, { ...FOUND, caps: [{ ...ROAMING, used: '50.000000', reserved: '0' }] }]
  open()
  expect((await panel()).getByText('Reached. This usage has stopped.')).toBeTruthy()
})

test('a cap is reached when no step of the price fits any more', async () => {
  const prices = [{ ratingGroup: 20, unit: 'BYTE' as const, stepUnits: 102_400, net: '0.003', gross: '0.0036' }]
  answers[`GET ${API}/caps`] = [200, { ...FOUND, caps: [{ ...ROAMING, prices, used: '49.998000', reserved: '0' }] }]
  open()
  expect((await panel()).getByText('Reached. This usage has stopped.')).toBeTruthy()
})

test('who may only read does not lift', async () => {
  answers['GET /auth/me'] = [200, { ...AGENT, permissions: ['customer.read', 'balance.read'] }]
  open()
  expect((await panel()).queryByRole('button', { name: 'Lift the cap' })).toBeNull()
})

test('no cap yet and a failure are told apart', async () => {
  answers[`GET ${API}/caps`] = [200, { ...FOUND, caps: [] }]
  open()
  expect(await screen.findByText('No spending cap yet')).toBeTruthy()
  cleanup()
  answers[`GET ${API}/caps`] = [500, { status: 500, detail: 'broken' }]
  open()
  expect(await screen.findByText('The spending caps could not be loaded', {}, { timeout: 10_000 })).toBeTruthy()
}, 20_000)
