import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { DiscardRequest, SuspenseDetail, SuspenseItem, UsageFile, UsageSource } from '../generated/mediation'
import { NADIA } from '../session/testing'

const API = '/api/mediation/v1'
const PAGE = '/console/mediation'
const TOMAS = { ...NADIA, id: 'p-tomas', username: 'tomas.billing', permissions: ['mediation.operate'] }
const GRETA = { ...NADIA, id: 'p-greta', username: 'greta.finance', permissions: ['mediation.discard.approve'] }

const SOURCE: UsageSource = {
  code: 'LK-PGW-01',
  format: 'clg-csv-1',
  active: true,
  overlapsLive: true,
  lastSequence: 9,
  lastFileAt: '2027-01-16T08:00:00Z',
  expectedEveryMinutes: 60,
  silent: true,
  gaps: [
    { from: 3, to: 3, openedAt: '2027-01-16T08:00:00Z' },
    { from: 6, to: 8, openedAt: '2027-01-16T08:00:00Z' },
  ],
}

const FILE: UsageFile = {
  id: 'f-1',
  source: 'LK-PGW-01',
  name: 'usage-9.csv',
  sha256: 'ab'.repeat(32),
  size: 123456,
  sequence: 9,
  state: 'DONE',
  records: 1000,
  received: 1000,
  accepted: 950,
  duplicate: 30,
  suspended: 20,
  rejected: 0,
  uploadedBy: 'tomas.billing',
  receivedAt: '2027-01-16T08:00:00Z',
}

const RECORD: SuspenseItem = {
  id: 's-1',
  source: 'LK-PGW-01',
  fileId: 'f-1',
  fileName: 'usage-9.csv',
  reason: 'UNKNOWN_IDENTIFIER',
  recordId: 'rec-000981',
  ratingGroup: '10',
  start: '2027-01-16T07:00:00Z',
  units: '5242880',
  state: 'OPEN',
  attempts: 1,
  receivedAt: '2027-01-16T08:00:05Z',
}

const DETAIL: SuspenseDetail = {
  record: RECORD,
  raw: {
    recordId: 'rec-000981',
    identifierKind: 'SUPI',
    identifier: 'imsi-999700000009999',
    ratingGroup: '10',
    start: '2027-01-16T07:00:00Z',
    seconds: '600',
    uplink: '1048576',
    downlink: '4194304',
    part: '1',
    last: 'F',
  },
}

const ASKED: DiscardRequest = {
  id: 'd-1',
  note: 'Test traffic of the vendor',
  records: 20,
  units: '104857600',
  reasons: [{ name: 'UNKNOWN_IDENTIFIER', records: 20 }],
  sources: [{ name: 'LK-PGW-01', records: 20 }],
  firstDay: '2027-01-16',
  lastDay: '2027-01-16',
  state: 'OPEN',
  requestedBy: 'tomas.billing',
  requestedAt: '2027-01-16T09:00:00Z',
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

const open = (address: string) => render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)
const callsTo = (what: string) => server.mock.calls.filter(([url, options]) => `${options?.method ?? 'GET'} ${url as string}` === `${what}`)
const sentTo = (what: string) => JSON.parse(callsTo(what).at(-1)?.[1]?.body as string) as unknown
const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }))
const dialogOf = async (title: RegExp) => within((await screen.findByText(title, { selector: '.ant-modal-title' })).closest<HTMLElement>('[role=dialog]') ?? document.body)

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, TOMAS],
    [`GET ${API}/sources`]: [200, { items: [SOURCE] }],
    [`GET ${API}/files`]: [200, { items: [FILE] }],
    [`GET ${API}/files/f-1`]: [200, FILE],
    [`GET ${API}/suspense/summary`]: [200, { items: [{ reason: 'UNKNOWN_IDENTIFIER', records: 20, oldestAt: '2027-01-16T08:00:05Z' }] }],
    [`GET ${API}/suspense`]: [200, { items: [RECORD] }],
    [`GET ${API}/suspense/records/s-1`]: [200, DETAIL],
    [`GET ${API}/suspense/discard-requests?state=OPEN`]: [200, { items: [ASKED] }],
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

test('a source shows its silence and the files that are missing', async () => {
  open(PAGE)
  const sources = within(await screen.findByRole('table', { name: 'Sources' }))
  expect(sources.getByText('Silent')).toBeTruthy()
  expect(sources.getByText('3, 6 to 8')).toBeTruthy()
  expect(sources.getByText('Every hour')).toBeTruthy()
})

test('a file shows where each record went', async () => {
  open(PAGE)
  expect(await screen.findByText('950 accepted, 30 duplicate, 20 in suspense')).toBeTruthy()
})

test('no source and no file yet say what to do', async () => {
  answers[`GET ${API}/sources`] = [200, { items: [] }]
  answers[`GET ${API}/files`] = [200, { items: [] }]
  open(PAGE)
  expect(await screen.findByText('No source yet')).toBeTruthy()
  expect(await screen.findByText('No file yet')).toBeTruthy()
})

test('a file that is being read shows how far it is', async () => {
  answers[`GET ${API}/files`] = [200, { items: [{ ...FILE, state: 'PROCESSING', received: 400, accepted: 400, duplicate: 0, suspended: 0 }] }]
  open(PAGE)
  expect(await screen.findByText('Being read')).toBeTruthy()
  expect(screen.getByText('40 %')).toBeTruthy()
})

test('a refused file names the reason and the line', async () => {
  const refused = { ...FILE, state: 'REJECTED', accepted: 0, duplicate: 0, suspended: 0, rejected: 1000, rejectReason: 'FILE_TRAILER_MISMATCH', rejectLine: 1002 }
  answers[`GET ${API}/files`] = [200, { items: [refused] }]
  answers[`GET ${API}/files/f-1`] = [200, refused]
  open(`${PAGE}?open=f-1`)
  const alert = await screen.findByRole('alert')
  expect(alert.textContent).toContain('do not match the records')
  expect(alert.textContent).toContain('line 1,002')
})

test('an upload sends the file and opens it', async () => {
  answers[`POST ${API}/files`] = [202, { ...FILE, state: 'RECEIVED' }]
  open(PAGE)
  await press('Upload file')
  const dialog = await dialogOf(/^Upload file:/)
  const button = dialog.getByRole('button', { name: 'Upload file' })
  expect((button as HTMLButtonElement).disabled).toBe(true)
  const file = new File(['H,clg-csv-1,LK-PGW-01,9'], 'usage-9.csv', { type: 'text/csv' })
  await userEvent.upload(dialog.getByLabelText('Usage file'), file)
  await userEvent.click(button)
  await waitFor(() => {
    expect(callsTo(`POST ${API}/files`)).toHaveLength(1)
  })
  expect(((callsTo(`POST ${API}/files`)[0]?.[1]?.body as FormData).get('file') as File).name).toBe('usage-9.csv')
  expect(await screen.findByText('SHA-256')).toBeTruthy()
})

test('a file that was given in before is refused with the reason', async () => {
  answers[`POST ${API}/files`] = [409, { status: 409, detail: 'This file was given in before.' }]
  open(PAGE)
  await press('Upload file')
  const dialog = await dialogOf(/^Upload file:/)
  await userEvent.upload(dialog.getByLabelText('Usage file'), new File(['H'], 'again.csv', { type: 'text/csv' }))
  await userEvent.click(dialog.getByRole('button', { name: 'Upload file' }))
  expect(await screen.findByText('This file was given in before.')).toBeTruthy()
})

test('a file that is too large is not sent', async () => {
  open(PAGE)
  await press('Upload file')
  const dialog = await dialogOf(/^Upload file:/)
  const file = new File(['H'], 'large.csv', { type: 'text/csv' })
  Object.defineProperty(file, 'size', { value: 64 * 1024 ** 2 + 1 })
  await userEvent.upload(dialog.getByLabelText('Usage file'), file)
  expect(dialog.getByRole('alert').textContent).toContain('larger than 64 MiB')
  expect(dialog.getByRole<HTMLButtonElement>('button', { name: 'Upload file' }).disabled).toBe(true)
})

test('the suspense is grouped by reason and a group is tried again', async () => {
  answers[`POST ${API}/suspense/reprocess`] = [200, { accepted: 3, duplicate: 0, suspended: 17 }]
  open(`${PAGE}?tab=suspense`)
  await press('Try again: Unknown line')
  await userEvent.click((await dialogOf(/20 records, unknown line/)).getByRole('button', { name: 'Try again' }))
  expect(await screen.findByText('3 accepted, 0 duplicate, 17 still in suspense.')).toBeTruthy()
  expect(sentTo(`POST ${API}/suspense/reprocess`)).toEqual({ reason: 'UNKNOWN_IDENTIFIER' })
})

test('the list never shows the identifier, one opened record does and can be repaired', async () => {
  answers[`POST ${API}/suspense/reprocess`] = [200, { accepted: 1, duplicate: 0, suspended: 0 }]
  open(`${PAGE}?tab=suspense`)
  await userEvent.click(await screen.findByText('rec-000981'))
  expect(await screen.findByText('SUPI imsi-999700000009999')).toBeTruthy()
  const field = screen.getByLabelText('Identifier of the line')
  await userEvent.clear(field)
  await userEvent.type(field, 'imsi-999700000000001')
  await press('Repair and try again')
  await userEvent.click((await dialogOf(/Repair and try again/)).getByRole('button', { name: 'Repair and try again' }))
  expect(await screen.findByText('1 accepted, 0 duplicate, 0 still in suspense.')).toBeTruthy()
  expect(sentTo(`POST ${API}/suspense/reprocess`)).toEqual({ ids: ['s-1'], fix: { identifierKind: 'SUPI', identifier: 'imsi-999700000000001' } })
  expect(callsTo(`GET ${API}/suspense/records/s-1`)).toHaveLength(1)
}, 20_000)

test('a discard needs a reason and is asked for', async () => {
  answers[`POST ${API}/suspense/discard-requests`] = [201, ASKED]
  open(`${PAGE}?tab=suspense`)
  await press('Ask to discard: Unknown line')
  const dialog = await dialogOf(/^Ask to discard:/)
  const button = dialog.getByRole('button', { name: 'Ask to discard' })
  expect((button as HTMLButtonElement).disabled).toBe(true)
  await userEvent.type(dialog.getByRole('textbox'), 'Test traffic')
  await userEvent.click(button)
  expect(await screen.findByText('Asked to discard 20 records.')).toBeTruthy()
  expect(sentTo(`POST ${API}/suspense/discard-requests`)).toEqual({ reason: 'UNKNOWN_IDENTIFIER', note: 'Test traffic' })
})

test('the approver sees what is given up and approves it once', async () => {
  answers['GET /auth/me'] = [200, GRETA]
  answers[`POST ${API}/suspense/discard-requests/d-1/approve`] = [200, { ...ASKED, state: 'APPROVED' }]
  open(`${PAGE}/discards`)
  await userEvent.click(await screen.findByText('Test traffic of the vendor'))
  expect(await screen.findByText('Unknown line: 20')).toBeTruthy()
  await press('Approve')
  await userEvent.click((await dialogOf(/discard 20 records/)).getByRole('button', { name: 'Approve' }))
  expect(await screen.findByText('The records were discarded.')).toBeTruthy()
  const [call] = callsTo(`POST ${API}/suspense/discard-requests/d-1/approve`)
  expect(new Headers(call?.[1]?.headers).get('idempotency-key')).toBeTruthy()
})

test('who asked cannot decide', async () => {
  answers['GET /auth/me'] = [200, { ...GRETA, username: 'tomas.billing' }]
  open(`${PAGE}/discards?open=d-1`)
  expect(await screen.findByText(/You asked for this yourself/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull()
})

test('each part is closed to the other role', async () => {
  open(`${PAGE}/discards`)
  expect(await screen.findByText(/You may not open this page/)).toBeTruthy()
  cleanup()
  answers['GET /auth/me'] = [200, GRETA]
  open(PAGE)
  expect(await screen.findByText(/You may not open this page/)).toBeTruthy()
  expect(server.mock.calls.some(([url]) => (url as string).endsWith('/files'))).toBe(false)
})
