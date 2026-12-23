import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from './App'
import { ADA, NADIA, PAT } from './session/testing'

const NONE = { items: [] }

function Broken(): never {
  throw new Error('bug')
}

const server = vi.fn<typeof fetch>()
const leave = vi.fn<(address: string) => void>()

function answer(status: number, content: unknown) {
  return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': 'application/json' } }))
}

function standAt(address: string) {
  const { pathname, search, hash } = new URL(address, 'http://localhost')
  vi.stubGlobal('location', { pathname, search, hash, replace: leave, reload: vi.fn() })
}

function open(address: string) {
  standAt(address)
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

function signedInAs(person: object, list: () => Promise<Response> = () => answer(200, NONE)) {
  server.mockImplementation((url) => (url === '/auth/me' ? answer(200, person) : list()))
}

beforeEach(() => {
  server.mockImplementation((url) => answer(200, url === '/auth/me' ? NADIA : NONE))
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  server.mockReset()
  leave.mockReset()
})

test.each([
  ['/', ADA, 'Staff logins'],
  ['/console', ADA, 'Staff logins'],
  ['/console', PAT, 'Dead letters'],
  ['/console', NADIA, 'Nothing here for you yet'],
  ['/care', NADIA, 'Self-care'],
  ['/console/nowhere', NADIA, 'Page not found'],
])('%s opens for %o "%s"', async (path, person, heading) => {
  signedInAs(person)
  render(<App router={createMemoryRouter(routes, { initialEntries: [path] })} />)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
})

test.each([
  ['stops', { Component: Broken }],
  ['does not load', { lazy: () => Promise.reject(new TypeError('Failed to fetch dynamically imported module')) }],
])('a page that %s keeps the menu, and the next page works', async (_name, broken) => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  signedInAs(ADA)
  const pages = routes.at(-1)?.children?.[0]?.children?.[0]?.children ?? []
  pages.unshift({ path: '/broken', ...broken })
  const router = createMemoryRouter(routes, { initialEntries: ['/console/nowhere'] })
  render(<App router={router} />)
  await act(() => router.navigate('/broken'))
  pages.shift()
  expect(await screen.findByText('This page could not be shown')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Staff logins' }))
  expect(await screen.findByRole('heading', { level: 1, name: 'Staff logins' })).toBeTruthy()
})

test('staff of a closed operator read why and can sign out', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  server.mockImplementation((url) =>
    url === '/auth/me' ? answer(403, { status: 403, detail: 'This operator is closed.' }) : Promise.resolve(new Response(null, { status: 204 })),
  )
  open('/console')
  expect(await screen.findByText(/This operator is closed/)).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Sign out' }))
  expect(server.mock.calls.at(-1)?.[0]).toBe('/auth/logout')
  await waitFor(() => {
    expect(leave).toHaveBeenCalledWith('/login?reason=signed-out')
  })
})

test('a person who is not signed in goes straight to the login and comes back to the same page', async () => {
  server.mockImplementation(() => answer(401, { status: 401, type: 'urn:chargeline:problem:login.required' }))
  open('/console?after=9&q=a%26b')
  await waitFor(() => {
    expect(leave).toHaveBeenCalledWith(`/auth/login?return=${encodeURIComponent('/console?after=9&q=a%26b')}`)
  })
  expect(screen.queryByRole('alert')).toBeNull()
})

test('a session that ends while the page is open says so and keeps the page', async () => {
  server.mockImplementation((url) => (url === '/auth/me' ? answer(200, ADA) : answer(401, { status: 401 })))
  open('/console/users')
  await waitFor(() => {
    expect(leave).toHaveBeenCalledWith('/login?reason=expired&return=%2Fconsole%2Fusers')
  })
})

test('without the session store the login page says why', async () => {
  server.mockImplementation(() => answer(503, { status: 503, type: 'urn:chargeline:problem:sessions.unavailable', detail: 'x' }))
  open('/care')
  await waitFor(() => {
    expect(leave).toHaveBeenCalledWith('/login?reason=sessions&return=%2Fcare')
  })
})

test('a server that does not answer at the start is explained', async () => {
  server.mockImplementation(() => Promise.reject(new TypeError('Failed to fetch')))
  open('/console')
  expect(await screen.findByText('The server cannot be reached. Try again in a moment.')).toBeTruthy()
  expect(leave).not.toHaveBeenCalled()
})

test('who is signed in is asked once, not again for each filter', async () => {
  const router = open('/console')
  expect(await screen.findByText('Nadia Brandt')).toBeTruthy()
  await act(() => router.navigate('/console?q=x'))
  await act(() => router.navigate('/care'))
  expect(server.mock.calls.filter(([url]) => url === '/auth/me')).toHaveLength(1)
})

test('a page of a person who signed out in another tab loads again for the new person', async () => {
  let person = NADIA
  server.mockImplementation((url) => answer(200, url === '/auth/me' ? person : NONE))
  open('/care')
  await screen.findByText('Nadia Brandt')
  fireEvent.focus(window)
  await waitFor(() => {
    expect(server.mock.calls.filter(([url]) => url === '/auth/me')).toHaveLength(2)
  })
  expect(location.reload).not.toHaveBeenCalled()
  person = { ...NADIA, id: 'sam', name: 'Sam Quill' }
  fireEvent.focus(window)
  await waitFor(() => {
    expect(location.reload).toHaveBeenCalled()
  })
})

test('a server that does not answer when the person comes back leaves the page alone', async () => {
  open('/care')
  await screen.findByText('Nadia Brandt')
  server.mockImplementation(() => Promise.reject(new TypeError('Failed to fetch')))
  fireEvent.focus(window)
  await waitFor(() => {
    expect(server.mock.calls).toHaveLength(2)
  })
  expect(screen.getByText('Nadia Brandt')).toBeTruthy()
  expect(location.reload).not.toHaveBeenCalled()
})

test('signing out sends the proof that the page is ours and leaves', async () => {
  vi.spyOn(document, 'cookie', 'get').mockReturnValue('other=1; __Host-cl-csrf=proof-1')
  open('/care')
  await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))
  await waitFor(() => {
    expect(leave).toHaveBeenCalledWith('/login?reason=signed-out')
  })
  const [, options] = server.mock.calls.find(([url]) => url === '/auth/logout') ?? []
  expect(options?.method).toBe('POST')
  expect(new Headers(options?.headers).get('X-XSRF-TOKEN')).toBe('proof-1')
})

test('a sign-out that fails is not shown as done', async () => {
  server.mockImplementation((url) => (url === '/auth/me' ? answer(200, NADIA) : answer(503, { status: 503, detail: 'Sessions cannot be read right now.' })))
  open('/care')
  await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))
  expect(await screen.findByText('You are still signed in. Sessions cannot be read right now.')).toBeTruthy()
  expect(leave).not.toHaveBeenCalled()
})

test.each([
  ['', 'Sign in to Chargeline'],
  ['?reason=expired', 'Your session has ended'],
  ['?reason=signed-out', 'You are signed out'],
  ['?reason=failed', 'The sign-in did not finish'],
  ['?reason=unavailable', 'Nobody can sign in right now'],
  ['?reason=sessions', 'Everybody has been signed out'],
  ['?reason=limited', 'Too many people are signing in'],
  ['?reason=constructor', 'Sign in to Chargeline'],
])('/login%s says "%s" and asks nobody who is signed in', async (reason, heading) => {
  open(`/login${reason}`)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Sign in' }).getAttribute('href')).toBe('/auth/login')
  expect(server).not.toHaveBeenCalled()
})

test('the sign-in link keeps the page the person had open', async () => {
  open('/login?reason=expired&return=%2Fconsole%3Fq%3Da%2526b')
  const link = await screen.findByRole('link', { name: 'Sign in' })
  expect(link.getAttribute('href')).toBe(`/auth/login?return=${encodeURIComponent('/console?q=a%26b')}`)
})

test.each([
  ['an agent', NADIA, []],
  ['an administrator', ADA, ['Staff logins']],
  ['an administrator of the platform', PAT, ['Dead letters']],
])('the menu of %s shows only what the person may open', async (_name, person, tasks) => {
  signedInAs(person)
  open('/console')
  const menu = await screen.findByRole('navigation', { name: 'Main' })
  expect(within(menu).queryAllByRole('link').map((link) => link.textContent)).toEqual(tasks)
})

test.each([
  ['/console/users', PAT, 'Dead letters', 'user.manage'],
  ['/console/users/new', PAT, 'Dead letters', 'user.manage'],
  ['/console/ops/dead-letters', ADA, 'Staff logins', 'ops.deadletter'],
])('%s without the permission names it and asks the service nothing', async (path, person, other, permission) => {
  signedInAs(person)
  open(path)
  expect(await screen.findByText('You may not open this page')).toBeTruthy()
  expect(screen.getByRole('link', { name: other }).getAttribute('aria-current')).toBeNull()
  expect(screen.getByText(permission)).toBeTruthy()
  expect(server.mock.calls.map(([url]) => url)).toEqual(['/auth/me'])
})

test('the head names the operator the person works for', async () => {
  open('/console')
  expect(await screen.findByText('Larkfield Mobile')).toBeTruthy()
})

test('a person who works for no operator gets a page that works', async () => {
  signedInAs({ ...NADIA, tenant: undefined, roles: ['platform-admin'], permissions: ['ops.reindex'] })
  open('/console')
  expect(await screen.findByRole('heading', { level: 1, name: 'Nothing here for you yet' })).toBeTruthy()
  expect(screen.getByText('Nadia Brandt')).toBeTruthy()
})

test('times are shown in the zone of the operator, not of the browser', async () => {
  const letter = { id: 'l1', target: 'commerce.probe.v1', reason: 'Refused', failedAt: '2027-02-28T23:00:00Z', replayable: true }
  signedInAs({ ...PAT, tenant: { slug: 'quillon', name: 'Quillon', currency: 'USD', zone: 'Pacific/Auckland' } }, () => answer(200, { items: [letter], more: false }))
  open('/console')
  await screen.findByText('commerce.probe.v1')
  expect(document.querySelector('time')?.textContent).toContain('12:00')
})

test('self-care has no menu for staff', async () => {
  signedInAs(ADA)
  open('/care')
  await screen.findByRole('heading', { level: 1, name: 'Self-care' })
  expect(screen.queryByRole('navigation')).toBeNull()
  expect(screen.getByRole('button', { name: 'Sign out' })).toBeTruthy()
})

test('what the server refuses is not asked again', async () => {
  signedInAs(ADA, () => answer(429, { status: 429, detail: 'Wait a few seconds and try again.' }))
  open('/console')
  expect(await screen.findByText('Wait a few seconds and try again.')).toBeTruthy()
  expect(server.mock.calls).toHaveLength(2)
})
