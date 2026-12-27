import { act, cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Session, SessionDetail } from '../generated/charging'
import type { Account } from '../generated/commerce'
import { NADIA } from '../session/testing'

const API = '/api/charging/v1'
const READER = { ...NADIA, permissions: ['customer.read', 'balance.read', 'usage.read'] }
const PAGE = '/console/accounts/a-1/sessions'
const MIB = 1_048_576

const ACCOUNT: Account = {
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
}

const RUNNING: Session = {
  id: 's-1',
  accountId: 'a-1',
  subscriptionId: 'l-1',
  line: '+9995550101',
  currency: 'EUR',
  state: 'OPEN',
  chargingId: '4711',
  openedAt: '2027-01-05T10:00:00Z',
  lastRequestAt: '2027-01-05T10:20:00Z',
  expiresAt: '2027-01-05T11:25:00Z',
  anomalies: ['SEQUENCE_GAP'],
  usage: [{ ratingGroup: 10, unit: 'BYTE', used: 29 * MIB, cost: '0.049200' }],
}

const MESSAGE: Session = {
  ...RUNNING,
  id: 's-2',
  state: 'RELEASED',
  expiresAt: undefined,
  closedAt: '2027-01-05T09:00:00Z',
  anomalies: [],
  usage: [{ ratingGroup: 40, unit: 'MESSAGE', used: 1, cost: '0.000000' }],
}

const STOPPED: Session = { ...MESSAGE, id: 's-3', state: 'ABORTED', abortReason: 'LINE_BARRED', usage: [{ ratingGroup: 10, unit: 'BYTE', used: 3 * MIB, cost: '0.000000' }] }

const DETAIL: SessionDetail = {
  session: RUNNING,
  notices: [
    { kind: 'REAUTHORIZATION', reason: 'OFFERS_CHANGED', state: 'UNHEARD', askedAt: '2027-01-05T10:21:00Z', tries: 5, lastTryAt: '2027-01-05T10:22:00Z', lastStatus: 500 },
    { kind: 'REAUTHORIZATION', reason: 'MONEY_CAME', state: 'WAITING', askedAt: '2027-01-05T10:19:00Z', tries: 0 },
  ],
  calls: [
    { sequence: 3, kind: 'UPDATE', at: '2027-01-05T10:20:00Z', status: 200, grants: [{ ratingGroup: 10, unit: 'BYTE', result: 'SUCCESS', granted: 6 * MIB, last: true }] },
    { sequence: 2, kind: 'UPDATE', at: '2027-01-05T10:10:00Z', status: 200, grants: [{ ratingGroup: 10, unit: 'BYTE', result: 'QUOTA_LIMIT_REACHED', last: false }] },
    { sequence: 1, kind: 'CREATE', at: '2027-01-05T10:00:00Z', status: 201, grants: [{ ratingGroup: 10, unit: 'BYTE', result: 'SUCCESS', granted: 10 * MIB, last: false }] },
  ],
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

function open(address: string) {
  render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)
}

const asked = (url: string) => server.mock.calls.filter(([address]) => address === url).length

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, READER],
    'GET /api/commerce/v1/accounts/a-1': [200, ACCOUNT],
    [`GET ${API}/sessions?accountId=a-1`]: [200, { items: [RUNNING, MESSAGE, STOPPED] }],
    [`GET ${API}/sessions?accountId=a-1&state=EXPIRED`]: [200, { items: [] }],
    [`GET ${API}/sessions/s-1`]: [200, DETAIL],
    [`GET ${API}/sessions/s-2`]: [200, { session: MESSAGE, calls: [], notices: [] }],
    [`GET ${API}/sessions/s-3`]: [
      200,
      { session: STOPPED, calls: [], notices: [{ kind: 'ABORT_CHARGING', reason: 'LINE_BARRED', state: 'TOLD', askedAt: '2027-01-05T09:00:00Z', tries: 1, lastStatus: 204 }] },
    ],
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

test('each session says what was used, what it cost and whether it still runs', async () => {
  open(PAGE)
  const running = within(await screen.findByRole('row', { name: /29 MiB/ }))
  expect(running.getByText('Home data 29 MiB')).toBeTruthy()
  expect(running.getByText(/^EUR.0\.0492$/)).toBeTruthy()
  expect(running.getByText('Running')).toBeTruthy()
  expect(running.getByText('1 unusual')).toBeTruthy()
  const message = within(screen.getByRole('row', { name: /Text messages/ }))
  expect(message.getByText('Ended')).toBeTruthy()
  expect(message.queryByText(/EUR/)).toBeNull()
  expect((await screen.findByRole('link', { name: 'LK-100004' })).getAttribute('href')).toBe('/console/customers/c-1?tab=balances&account=a-1')
})

test('an open session shows every call, what was granted and what was unusual', async () => {
  open(`${PAGE}?open=s-1`)
  const drawer = within(await screen.findByRole('dialog', { name: 'Session of +9995550101' }))
  const calls = within(await drawer.findByRole('table', { name: 'Calls of the network' }))
  expect(calls.getAllByRole('row').slice(1).map(({ textContent }) => textContent)).toEqual([
    expect.stringMatching(/^3\. Reported and asked for more.*6 MiB, the last that is left$/),
    expect.stringMatching(/^2\. Reported and asked for more.*nothing, no allowance and no money is left$/),
    expect.stringMatching(/^1\. Started.*10 MiB$/),
  ])
  expect(drawer.getByText(/never arrived/)).toBeTruthy()
  expect(drawer.getByText('4711')).toBeTruthy()
})

test('a session says when it ends by itself and what the network was told', async () => {
  open(`${PAGE}?open=s-1`)
  const notices = within(await screen.findByRole('table', { name: 'Notices to the network' }))
  expect(notices.getAllByRole('row').slice(1).map(({ textContent }) => textContent)).toEqual([
    expect.stringMatching(/^Ask again, the plan changed.*Given up, the network did not take it5 tries, last answer 500$/),
    expect.stringMatching(/^Ask again, money came in.*On its way$/),
  ])
  expect(screen.getByText('Ends by itself')).toBeTruthy()
  expect(screen.queryByText('Why it ended')).toBeNull()
})

test('a session that we stopped says why', async () => {
  open(`${PAGE}?open=s-3`)
  expect(await screen.findByText('The line was suspended or barred.')).toBeTruthy()
  expect((await screen.findByRole('table', { name: 'Notices to the network' })).textContent).toMatch(/Stop, the line was suspended or barred.*Taken1 try, last answer 204$/)
  expect(screen.queryByText('Ends by itself')).toBeNull()
})

test('a session that fell silent says that its quota is free again', async () => {
  answers[`GET ${API}/sessions/s-3`] = [200, { session: { ...STOPPED, state: 'EXPIRED', abortReason: undefined }, calls: [], notices: [] }]
  open(`${PAGE}?open=s-3`)
  expect(await screen.findByText('No report came in time, so what was kept is free again.')).toBeTruthy()
})

test('a session whose calls are gone says why', async () => {
  open(`${PAGE}?open=s-2`)
  expect(await screen.findByText('The single calls are kept for seven days.')).toBeTruthy()
  expect(screen.getByText('Nothing beyond the allowance')).toBeTruthy()
})

test('the list can show the sessions of one state', async () => {
  open(PAGE)
  await userEvent.click(await screen.findByRole('combobox', { name: 'State' }))
  await userEvent.click(await screen.findByTitle('Never ended'))
  await vi.waitFor(() => {
    expect(asked(`${API}/sessions?accountId=a-1&state=EXPIRED`)).toBe(1)
  })
})

test('the list and a running session follow the network, an ended one does not', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  open(`${PAGE}?open=s-1`)
  await screen.findByRole('table', { name: 'Calls of the network' })
  await act(() => vi.advanceTimersByTimeAsync(5_100))
  expect(asked(`${API}/sessions?accountId=a-1`)).toBe(2)
  expect(asked(`${API}/sessions/s-1`)).toBe(2)
  cleanup()
  open(`${PAGE}?open=s-2`)
  await screen.findByText('The single calls are kept for seven days.')
  await act(() => vi.advanceTimersByTimeAsync(5_100))
  expect(asked(`${API}/sessions/s-2`)).toBe(1)
})

test('who may not see use does not get the page', async () => {
  answers['GET /auth/me'] = [200, { ...READER, permissions: ['customer.read', 'balance.read'] }]
  open(PAGE)
  expect(await screen.findByText('You may not open this page')).toBeTruthy()
  expect(server.mock.calls.some(([url]) => (url as string).startsWith(API))).toBe(false)
})
