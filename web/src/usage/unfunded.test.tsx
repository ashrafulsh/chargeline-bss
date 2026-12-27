import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { UnfundedEntry } from '../generated/charging'
import { NADIA } from '../session/testing'

const LIST = 'GET /api/charging/v1/unfunded-usage'
const PAGE = '/console/charging/unfunded'
const READER = { ...NADIA, permissions: ['customer.read', 'usage.unfunded.read'] }

const LATE: UnfundedEntry = {
  id: 'u-1',
  at: '2027-01-05T10:00:00Z',
  reason: 'CAP',
  ratingGroup: 20,
  unit: 'BYTE',
  units: '1048576.000000',
  listValue: '0.022000',
  currency: 'EUR',
  accountId: 'a-1',
  customerId: 'c-1',
}

const STRANGER: UnfundedEntry = { id: 'u-2', at: '2027-01-04T10:00:00Z', reason: 'NO_LINE', ratingGroup: 10, unit: 'BYTE', units: '2097152', currency: 'EUR' }

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

const open = (address: string) => render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)

beforeEach(() => {
  answers = { 'GET /auth/me': [200, READER], [LIST]: [200, { items: [LATE, STRANGER] }] }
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

test('every entry says why nobody pays and what it was worth', async () => {
  open(PAGE)
  expect(await screen.findByText('Past a spending cap')).toBeTruthy()
  expect(screen.getByText('Roaming data')).toBeTruthy()
  expect(screen.getByText('1 MiB')).toBeTruthy()
  expect(screen.getByText(/^EUR.0\.022$/)).toBeTruthy()
  expect(screen.getByText('No line was found')).toBeTruthy()
  expect(screen.getByText('No price')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'See the balances' }).getAttribute('href')).toBe('/console/customers/c-1?tab=balances&account=a-1')
})

test('the filters of the address are asked for', async () => {
  answers[`${LIST}?from=2027-01-04&to=2027-01-05&reason=CAP`] = [200, { items: [LATE] }]
  open(`${PAGE}?from=2027-01-04&to=2027-01-05&reason=CAP`)
  expect(await screen.findByText('1 MiB')).toBeTruthy()
  expect(screen.queryByText('2 MiB')).toBeNull()
})

test('nothing to show and a failure are told apart', async () => {
  answers[LIST] = [200, { items: [] }]
  open(PAGE)
  expect(await screen.findByText('All usage is paid for')).toBeTruthy()
  cleanup()
  answers[LIST] = [503, { status: 503, detail: 'later' }]
  open(PAGE)
  await userEvent.click(await screen.findByRole('button', { name: /try again/i }, { timeout: 10_000 }))
  expect(screen.queryByText('All usage is paid for')).toBeNull()
}, 20_000)

test('who may not see it gets no list', async () => {
  answers['GET /auth/me'] = [200, { ...READER, permissions: ['customer.read'] }]
  open(PAGE)
  expect(await screen.findByText(/You may not open this page/)).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Unfunded usage' })).toBeNull()
  expect(server.mock.calls.some(([url]) => (url as string).includes('unfunded'))).toBe(false)
})
