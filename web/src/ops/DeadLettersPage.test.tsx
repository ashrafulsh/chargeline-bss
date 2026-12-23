import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import { PAT } from '../session/testing'

const PAGE = '/console/ops/dead-letters'
const KAFKA = '/api/commerce/v1/ops/dead-letters?source=kafka&limit=100'
const LETTER = {
  id: 'signed.mark',
  target: 'commerce.probe.v1',
  consumer: 'probe',
  type: 'platform.probe',
  reason: 'IllegalStateException: refused on purpose',
  tries: 4,
  tenantId: '0190a000-0000-7000-8000-000000000001',
  failedAt: '2026-12-23T09:12:00Z',
  data: { label: 'first', msisdn: '***' },
}

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function open(address = PAGE) {
  render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)
}

beforeEach(() => {
  answers = { 'GET /auth/me': [200, PAT], [`GET ${KAFKA}`]: [200, { items: [LETTER], more: false }] }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    if (content === null) return Promise.resolve(new Response(null, { status }))
    return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': 'application/json' } }))
  })
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  server.mockReset()
})

test('the list says where a message was stuck, why and how often it was tried', async () => {
  open()
  expect((await screen.findByRole('row', { name: /commerce\.probe\.v1/ })).textContent).toMatch(/refused on purpose.*4/)
  expect(screen.queryByText(/There are older ones/)).toBeNull()
})

test('the address chooses the service and the kind, and an unknown one falls back', async () => {
  answers['GET /api/billing/v1/ops/dead-letters?source=rabbit&limit=100'] = [200, { items: [], more: false }]
  open(`${PAGE}?service=billing&source=rabbit`)
  expect(await screen.findByText('No dead letters')).toBeTruthy()
  expect(screen.getByText('Every job of this service was handled.')).toBeTruthy()
  cleanup()
  open(`${PAGE}?service=../../auth&source=x`)
  expect(await screen.findByRole('row', { name: /commerce\.probe\.v1/ })).toBeTruthy()
})

test('more than one page can hold is said', async () => {
  answers[`GET ${KAFKA}`] = [200, { items: [LETTER], more: true }]
  open()
  expect(await screen.findByText(/There are older ones/)).toBeTruthy()
})

test('a broker that is away is explained, not shown as an empty list', async () => {
  answers[`GET ${KAFKA}`] = [503, { status: 503, detail: 'The message broker does not answer. Try again in a moment.' }]
  open()
  expect(await screen.findByText('The message broker does not answer. Try again in a moment.')).toBeTruthy()
  expect(screen.queryByText('No dead letters')).toBeNull()
})

test('a message is handled again only with a reason, and then leaves the list', async () => {
  answers['POST /api/commerce/v1/ops/dead-letters/signed.mark/replay'] = [204, null]
  open(`${PAGE}?open=signed.mark`)
  const drawer = within(await screen.findByRole('dialog'))
  expect(await drawer.findByText(/"msisdn": "\*\*\*"/)).toBeTruthy()
  await userEvent.click(drawer.getByRole('button', { name: 'Replay' }))
  const question = within(screen.getByText('Replay: platform.probe').closest<HTMLElement>('[role=dialog]') as HTMLElement)
  const send = question.getByRole<HTMLButtonElement>('button', { name: 'Replay' })
  expect(send.disabled).toBe(true)
  await userEvent.type(question.getByRole('textbox'), 'the rate table is loaded now')
  answers[`GET ${KAFKA}`] = [200, { items: [], more: false }]
  await userEvent.click(send)
  expect(await screen.findByText('No dead letters')).toBeTruthy()
  const [, sent] = server.mock.calls.find(([, options]) => options?.method === 'POST') ?? []
  expect(JSON.parse(sent?.body as string)).toEqual({ reason: 'the rate table is loaded now' })
})

test('a replay that is refused says why and keeps the message', async () => {
  answers['POST /api/commerce/v1/ops/dead-letters/signed.mark/replay'] = [409, { status: 409, detail: 'This message was sent again already.' }]
  open(`${PAGE}?open=signed.mark`)
  await userEvent.click(await screen.findByRole('button', { name: 'Replay' }))
  const question = within(screen.getByText('Replay: platform.probe').closest<HTMLElement>('[role=dialog]') as HTMLElement)
  await userEvent.type(question.getByRole('textbox'), 'again')
  await userEvent.click(question.getByRole('button', { name: 'Replay' }))
  expect(await question.findByText('This message was sent again already.')).toBeTruthy()
  await waitFor(() => {
    expect(screen.getByRole('row', { name: /commerce\.probe\.v1/, hidden: true })).toBeTruthy()
  })
})

test('a message nobody can read is shown as such', async () => {
  answers[`GET ${KAFKA}`] = [200, { items: [{ id: 'signed.mark', target: 'commerce.probe.v1', reason: 'not an event' }], more: false }]
  open(`${PAGE}?open=signed.mark`)
  expect(await screen.findByText(/The message cannot be read/)).toBeTruthy()
})
