import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { UiProvider } from '../ui'
import { NoticesPage } from './NoticesPage'

const server = vi.fn<typeof fetch>()
const planned = {
  id: '019430c2-7a00-7000-8000-000000000001',
  body: 'Planned work on Sunday',
  createdAt: '2026-12-23T08:00:00Z',
  delivered: true,
}

function answer(status: number, content: unknown) {
  const type = status < 400 ? 'application/json' : 'application/problem+json'
  return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': type } }))
}

function show() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <UiProvider>
        <MemoryRouter>
          <NoticesPage />
        </MemoryRouter>
      </UiProvider>
    </QueryClientProvider>,
  )
}

function sentBodies() {
  return server.mock.calls.filter(([, options]) => options?.method === 'POST').map(([, options]) => options?.body)
}

beforeEach(() => {
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  server.mockReset()
})

test('says so when there is no notice', async () => {
  server.mockImplementation(() => answer(200, []))
  show()
  expect(await screen.findByText('No notices yet')).toBeTruthy()
})

test('shows a skeleton while the list is on its way', () => {
  server.mockImplementation(() => new Promise(() => undefined))
  show()
  expect(screen.getByRole('status', { name: 'Loading notices' })).toBeTruthy()
})

test('lists a notice with its state', async () => {
  server.mockImplementation(() => answer(200, [planned, { ...planned, id: 'other', body: 'Second', delivered: false }]))
  show()
  expect(await screen.findByText('Planned work on Sunday')).toBeTruthy()
  expect(screen.getByText('delivered')).toBeTruthy()
  expect(screen.getByText('pending')).toBeTruthy()
})

test('offers another try after an error', async () => {
  server.mockImplementationOnce(() => answer(503, { status: 503, detail: 'The database cannot be reached.' }))
  server.mockImplementation(() => answer(200, [planned]))
  show()
  expect(await screen.findByText('The database cannot be reached.')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Try again' }))
  expect(await screen.findByText('Planned work on Sunday')).toBeTruthy()
})

test.each([
  ['nothing', '', 'Write the notice first.'],
  ['blanks', '   ', 'Write the notice first.'],
  ['281 characters', 'x'.repeat(281), 'Use at most 280 characters, this has 281.'],
])('refuses %s under the field and sends nothing', async (_name, text, message) => {
  server.mockImplementation(() => answer(200, []))
  show()
  const field = screen.getByLabelText('Notice')
  if (text) {
    await userEvent.click(field)
    await userEvent.paste(text)
  }
  await userEvent.click(screen.getByRole('button', { name: 'Post notice' }))
  expect(await screen.findByText(message)).toBeTruthy()
  expect(sentBodies()).toEqual([])
})

test('counts characters the way the service does', async () => {
  server.mockImplementation((_url, options) => (options?.method === 'POST' ? answer(201, { id: planned.id }) : answer(200, [])))
  show()
  await userEvent.click(screen.getByLabelText('Notice'))
  await userEvent.paste('📡'.repeat(280))
  await userEvent.click(screen.getByRole('button', { name: 'Post notice' }))
  await waitFor(() => {
    expect(sentBodies()).toEqual([JSON.stringify({ body: '📡'.repeat(280) })])
  })
})

test('posts, empties the field and loads the list again', async () => {
  let posted = false
  server.mockImplementation((_url, options) => {
    posted ||= options?.method === 'POST'
    return options?.method === 'POST' ? answer(201, { id: planned.id }) : answer(200, posted ? [planned] : [])
  })
  show()
  await screen.findByText('No notices yet')
  await userEvent.type(screen.getByLabelText('Notice'), planned.body)
  await userEvent.click(screen.getByRole('button', { name: 'Post notice' }))
  expect(await screen.findByText('delivered')).toBeTruthy()
  expect(screen.getByLabelText<HTMLTextAreaElement>('Notice').value).toBe('')
})

test('keeps the text and shows the reason when the service refuses', async () => {
  server.mockImplementation((_url, options) =>
    options?.method === 'POST' ? answer(400, { status: 400, detail: 'The notice holds a character that is not text.' }) : answer(200, []),
  )
  show()
  await userEvent.type(screen.getByLabelText('Notice'), 'odd')
  await userEvent.click(screen.getByRole('button', { name: 'Post notice' }))
  expect(await screen.findByText('The notice holds a character that is not text.')).toBeTruthy()
  expect(screen.getByLabelText<HTMLTextAreaElement>('Notice').value).toBe('odd')
})

test('explains a server that does not answer', async () => {
  server.mockImplementation(() => Promise.reject(new TypeError('Failed to fetch')))
  show()
  expect(await screen.findByText('The server cannot be reached. Try again in a moment.')).toBeTruthy()
})

test('a write carries the proof that the page is ours', async () => {
  vi.spyOn(document, 'cookie', 'get').mockReturnValue('__Host-cl-csrf=proof-1')
  server.mockImplementation((_url, options) => (options?.method === 'POST' ? answer(201, { id: planned.id }) : answer(200, [])))
  show()
  await userEvent.type(screen.getByLabelText('Notice'), 'x')
  await userEvent.click(screen.getByRole('button', { name: 'Post notice' }))
  await waitFor(() => {
    expect(sentBodies()).toHaveLength(1)
  })
  const proofs = server.mock.calls.map(([, options]) => [options?.method, new Headers(options?.headers).get('X-XSRF-TOKEN')])
  expect(proofs).toContainEqual(['POST', 'proof-1'])
  expect(proofs).toContainEqual(['GET', null])
  vi.restoreAllMocks()
})
