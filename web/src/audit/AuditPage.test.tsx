import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import { ADA, INES } from '../session/testing'

const PAGE = '/console/audit'
const API = '/api/insight/v1/audit'
const ID = '0190a000-0000-7000-8000-000000000001'
const CHECK = '0190a000-0000-7000-8000-000000000002'
const ENTRY = {
  id: ID,
  service: 'commerce',
  seq: 44,
  at: '2026-12-24T08:14:03.123456Z',
  actorId: 'admin.larkfield',
  actorKind: 'USER',
  role: 'tenant-admin',
  action: 'user.change',
  subjectType: 'user',
  subjectId: 'nadia.agent',
}
const DETAIL = {
  entry: { ...ENTRY, reason: 'She married' },
  sourceIp: '203.0.113.7',
  before: { lastName: 'Brook', roles: ['agent'] },
  after: { lastName: 'Brooks', enabled: true },
  hash: 'ab'.repeat(32),
}

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function open(address = PAGE) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return () => router.state.location.search
}

function asked(start: string) {
  return server.mock.calls.map(([url]) => url as string).filter((url) => url.startsWith(start))
}

beforeEach(() => {
  answers = { 'GET /auth/me': [200, INES], [`GET ${API}`]: [200, { items: [ENTRY] }], [`GET ${API}/entries/${ID}`]: [200, DETAIL] }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    if (typeof content === 'string')
      return Promise.resolve(new Response(content, { status, headers: { 'content-type': 'text/csv', 'content-disposition': 'attachment' } }))
    return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': 'application/json' } }))
  })
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  server.mockReset()
})

test('the auditor lands on the trail, and the menu leads there', async () => {
  open('/console')
  expect(await screen.findByRole('heading', { level: 1, name: 'Audit trail' })).toBeTruthy()
  expect((await screen.findByRole('row', { name: /nadia\.agent/ })).textContent).toMatch(/2026.*admin\.larkfield.*user\.change.*nadia\.agent/)
  expect(screen.getAllByRole('link', { name: 'Audit trail' })[0]).toBeTruthy()
})

test('an administrator is refused and nothing is read', async () => {
  answers['GET /auth/me'] = [200, ADA]
  open()
  expect(await screen.findByText(/audit\.read/)).toBeTruthy()
  expect(asked(API)).toEqual([])
})

test('an entry shows the values before and after, and is read once', async () => {
  open()
  await userEvent.click(await screen.findByRole('row', { name: /nadia\.agent/ }))
  const drawer = within(await screen.findByRole('dialog'))
  const values = within(await drawer.findByRole('table'))
  expect(values.getAllByRole('row').map((row) => [...row.children].map((cell) => cell.textContent))).toEqual([
    ['Field', 'Before', 'After'],
    ['enabled', '–', 'true'],
    ['lastName', 'Brook', 'Brooks'],
    ['roles', 'agent', '–'],
  ])
  expect(drawer.getByText('She married')).toBeTruthy()
  expect(drawer.getByText('203.0.113.7')).toBeTruthy()
  expect(drawer.getByText('44 of commerce')).toBeTruthy()
  window.dispatchEvent(new Event('visibilitychange'))
  await waitFor(() => {
    expect(asked(`${API}/entries/`)).toHaveLength(1)
  })
  expect(asked(API)).toHaveLength(2)
})

test('an entry leads to its trace when there is a tool for it', async () => {
  const traceId = '4bf92f3577b34da6a3ce929d0e0e4736'
  answers[`GET ${API}/entries/${ID}`] = [200, { ...DETAIL, traceId, traceAddress: `http://tracing.test/${traceId}` }]
  open()
  await userEvent.click(await screen.findByRole('row', { name: /nadia\.agent/ }))
  const link = await screen.findByRole('link', { name: 'Open the trace' })
  expect(link.getAttribute('href')).toBe(`http://tracing.test/${traceId}`)
  expect(link.getAttribute('rel')).toBe('noreferrer')
})

test('an entry without a tool for traces has no link', async () => {
  answers[`GET ${API}/entries/${ID}`] = [200, { ...DETAIL, traceId: '4bf92f3577b34da6a3ce929d0e0e4736' }]
  open()
  await userEvent.click(await screen.findByRole('row', { name: /nadia\.agent/ }))
  expect(await screen.findByText('She married')).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Open the trace' })).toBeNull()
})

test('an entry without values says so, and one that cannot be read says why', async () => {
  answers[`GET ${API}/entries/${ID}`] = [200, { ...DETAIL, before: {}, after: {} }]
  open(`${PAGE}?open=${ID}`)
  expect(await screen.findByText('This entry holds no values.')).toBeTruthy()
  cleanup()
  answers[`GET ${API}/entries/${ID}`] = [404, { status: 404, detail: 'There is no such entry.' }]
  open(`${PAGE}?open=${ID}`)
  expect(await screen.findByText('There is no such entry.')).toBeTruthy()
})

test('a filter is sent when the name is complete, not at every letter', async () => {
  answers[`GET ${API}?actor=ada`] = [200, { items: [] }]
  const address = open()
  const person = await screen.findByLabelText('Person')
  await userEvent.type(person, 'ada')
  await new Promise((resolve) => setTimeout(resolve, 400))
  expect(address()).toBe('')
  await userEvent.keyboard('{Enter}')
  expect(await screen.findByText('Nothing matches these filters')).toBeTruthy()
  expect(address()).toBe('?actor=ada')
  expect(asked(API)).toEqual([API, `${API}?actor=ada`])
})

test('the address holds every filter and the page', async () => {
  const wanted = 'subjectId=nadia.agent&action=user.change&from=2026-12-01&to=2026-12-24'
  const sent = `${API}?actor=ada&${wanted}`
  answers[`GET ${sent}`] = [200, { items: [ENTRY], next: 'signed.mark' }]
  answers[`GET ${sent}&after=signed.mark`] = [200, { items: [{ ...ENTRY, id: CHECK, subjectId: 'older' }] }]
  const address = open(`${PAGE}?actor=ada&${wanted}`)
  await userEvent.click(await screen.findByRole('button', { name: 'Next page' }))
  expect(await screen.findByRole('row', { name: /older/ })).toBeTruthy()
  expect(address()).toContain('after=signed.mark')
})

test('the check reports every chain as whole', async () => {
  answers[`POST ${API}/verify`] = [202, { id: CHECK, askedAt: ENTRY.at }]
  answers[`GET ${API}/verifications/${CHECK}`] = [200, { id: CHECK, askedAt: ENTRY.at }]
  open()
  await userEvent.click(await screen.findByRole('button', { name: 'Check the trail' }))
  expect(await screen.findByText('Checking every entry. You can go on working.')).toBeTruthy()
  answers[`GET ${API}/verifications/${CHECK}`] = [200, { id: CHECK, askedAt: ENTRY.at, finishedAt: ENTRY.at, chains: [{ service: 'commerce', entries: 44 }] }]
  expect(await screen.findByText('Entries 1 to 44', undefined, { timeout: 3000 })).toBeTruthy()
  expect(screen.queryByText(/not whole/)).toBeNull()
})

test.each([
  ['GAP', 'Entry 2 is missing'],
  ['CHANGED', 'Entry 2 was changed afterwards'],
  ['REPEATED', 'Entry 2 is there twice'],
  ['STRAY', 'Entry 2 belongs to no chain'],
])('a broken chain (%s) is an alarm with the number', async (fault, text) => {
  const chains = [{ service: 'commerce', entries: 1, brokenAt: 2, fault }]
  answers[`POST ${API}/verify`] = [202, { id: CHECK, askedAt: ENTRY.at }]
  answers[`GET ${API}/verifications/${CHECK}`] = [200, { id: CHECK, askedAt: ENTRY.at, finishedAt: ENTRY.at, chains }]
  open()
  await userEvent.click(await screen.findByRole('button', { name: 'Check the trail' }))
  const alarm = await screen.findByRole('alert')
  expect(alarm.textContent).toContain('The trail is not whole.')
  expect(alarm.textContent).toContain(text)
})

test('a check that cannot start or be read says why', async () => {
  answers[`POST ${API}/verify`] = [503, { status: 503, detail: 'The database cannot be reached.' }]
  open()
  const button = await screen.findByRole('button', { name: 'Check the trail' })
  await userEvent.click(button)
  expect((await screen.findByRole('alert')).textContent).toBe('The check did not start. The database cannot be reached.')
  answers[`POST ${API}/verify`] = [202, { id: CHECK, askedAt: ENTRY.at }]
  answers[`GET ${API}/verifications/${CHECK}`] = [404, { status: 404, detail: 'There is no such entry.' }]
  await userEvent.click(button)
  await waitFor(() => {
    expect(screen.getByRole('alert').textContent).toBe('The result cannot be read. There is no such entry.')
  })
})

test('a check that never ends is given up', async () => {
  answers[`POST ${API}/verify`] = [202, { id: CHECK, askedAt: ENTRY.at }]
  answers[`GET ${API}/verifications/${CHECK}`] = [200, { id: CHECK, askedAt: ENTRY.at }]
  open()
  const button = await screen.findByRole('button', { name: 'Check the trail' })
  vi.useFakeTimers({ shouldAdvanceTime: true })
  try {
    fireEvent.click(button)
    expect(await screen.findByText(/Checking every entry/)).toBeTruthy()
    await act(() => vi.advanceTimersByTimeAsync(601_000))
    expect(screen.getByRole('alert').textContent).toBe(
      'The check did not finish within 10 minutes. Start it again, and tell the person who runs Chargeline if that does not help.',
    )
    const looks = asked(`${API}/verifications`).length
    await act(() => vi.advanceTimersByTimeAsync(60_000))
    expect(asked(`${API}/verifications`)).toHaveLength(looks)
  } finally {
    vi.useRealTimers()
  }
})

test('a file that breaks off is not saved', async () => {
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
  open()
  const button = await screen.findByRole('button', { name: 'Export CSV' })
  const half = new ReadableStream({
    start(stream) {
      stream.error(new TypeError('network error'))
    },
  })
  server.mockResolvedValue(new Response(half, { status: 200, headers: { 'content-type': 'text/csv', 'content-disposition': 'attachment' } }))
  await userEvent.click(button)
  expect((await screen.findByRole('alert')).textContent).toBe('Nothing was exported. The answer broke off. Try again in a moment.')
  expect(click).not.toHaveBeenCalled()
})

test('the export takes the filters, saves a file, and says when it failed', async () => {
  const create = vi.fn<(file: Blob) => string>(() => 'blob:table')
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: create, revokeObjectURL: vi.fn() }))
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
  answers[`GET ${API}?actor=ada`] = [200, { items: [ENTRY], next: 'signed.mark' }]
  answers[`GET ${API}?actor=ada&after=signed.mark`] = [200, { items: [ENTRY] }]
  answers[`GET ${API}/export?actor=ada`] = [200, '"Time"\r\n']
  open(`${PAGE}?actor=ada&after=signed.mark`)
  const button = await screen.findByRole('button', { name: 'Export CSV' })
  await userEvent.click(button)
  await waitFor(() => {
    expect(click).toHaveBeenCalledOnce()
  })
  expect(await create.mock.calls[0]?.[0].text()).toBe('"Time"\r\n')
  answers[`GET ${API}/export?actor=ada`] = [503, { status: 503, detail: 'The database cannot be reached.' }]
  await userEvent.click(button)
  expect((await screen.findByRole('alert')).textContent).toContain('Nothing was exported. The database cannot be reached.')
  expect(click).toHaveBeenCalledOnce()
})
