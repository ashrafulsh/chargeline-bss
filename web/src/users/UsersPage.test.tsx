import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import { ADA } from '../session/testing'

const USERS = '/api/commerce/v1/users'
const NADIA = { id: 'u-nadia', username: 'nadia.agent', firstName: 'Nadia', lastName: 'Brook', enabled: true }
const OTTO = { id: 'u-otto', username: 'otto.supervisor', firstName: 'Otto', lastName: 'Crane', enabled: false }

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function open(address: string) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

function sent(method: string) {
  return server.mock.calls.filter(([, options]) => options?.method === method).map(([url, options]) => [url, JSON.parse(options?.body as string) as unknown])
}

function versions() {
  return server.mock.calls.filter(([, options]) => options?.method === 'PATCH').map(([, options]) => new Headers(options?.headers).get('If-Match'))
}

function theQuestion() {
  const question = screen.getByText('Lock login: nadia.agent').closest<HTMLElement>('[role=dialog]')
  return within(question as HTMLElement)
}

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, ADA],
    [`GET ${USERS}`]: [200, { items: [NADIA, OTTO] }],
    [`GET ${USERS}/u-nadia`]: [200, { version: 'v1', user: NADIA, roles: ['agent'] }],
    [`GET ${USERS}/u-otto`]: [200, { version: 'v1', user: OTTO, roles: ['agent-supervisor'] }],
  }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': 'application/json' } }))
  })
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  server.mockReset()
})

test('the list says who can sign in', async () => {
  open('/console/users')
  expect((await screen.findByRole('row', { name: /Nadia Brook/ })).textContent).toMatch(/nadia\.agent.*can sign in/)
  expect(screen.getByRole('row', { name: /Otto Crane/ }).textContent).toMatch(/otto\.supervisor.*locked/)
})

test('the next page starts where the server said', async () => {
  answers[`GET ${USERS}`] = [200, { items: [NADIA], next: 'mark-1' }]
  answers[`GET ${USERS}?after=mark-1`] = [200, { items: [OTTO] }]
  open('/console/users')
  await userEvent.click(await screen.findByRole('button', { name: 'Next page' }))
  expect(await screen.findByRole('row', { name: /Otto Crane/ })).toBeTruthy()
})

test('new roles are saved for the open person only when they are asked for', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [200, { version: 'v1', user: NADIA, roles: ['agent', 'auditor'] }]
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  expect((await drawer.findByRole<HTMLInputElement>('checkbox', { name: /^Agent Serves/ })).checked).toBe(true)
  await userEvent.click(drawer.getByRole('checkbox', { name: /^Auditor/ }))
  expect(sent('PATCH')).toEqual([])
  await userEvent.click(drawer.getByRole('button', { name: 'Save roles' }))
  expect(await drawer.findByText('Roles saved.')).toBeTruthy()
  expect(sent('PATCH')).toEqual([[`${USERS}/u-nadia`, { roles: ['agent', 'auditor'] }]])
})

test('roles that somebody else changed meanwhile are shown before they can be overwritten', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [412, { status: 412, detail: 'Somebody changed this login meanwhile.' }]
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  await userEvent.click(await drawer.findByRole('checkbox', { name: /^Auditor/ }))
  answers[`GET ${USERS}/u-nadia`] = [200, { version: 'v2', user: NADIA, roles: ['billing-operator'] }]
  await userEvent.click(drawer.getByRole('button', { name: 'Save roles' }))
  await userEvent.click(await drawer.findByRole('button', { name: /newer/i }))
  await waitFor(() => {
    expect(drawer.getAllByRole<HTMLInputElement>('checkbox', { checked: true }).map((box) => box.value)).toEqual(['billing-operator'])
  })
  await userEvent.click(drawer.getByRole('checkbox', { name: /^Auditor/ }))
  await userEvent.click(drawer.getByRole('button', { name: 'Save roles' }))
  await waitFor(() => {
    expect(versions()).toEqual(['"v1"', '"v2"'])
  })
})

test('a lock of a login that changed meanwhile says so, and the second try is sent for the newer one', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [412, { status: 412, detail: 'Somebody changed this login meanwhile.' }]
  open('/console/users?open=u-nadia')
  await userEvent.click(await screen.findByRole('button', { name: 'Lock login' }))
  answers[`GET ${USERS}/u-nadia`] = [200, { version: 'v2', user: NADIA, roles: ['auditor'] }]
  const question = theQuestion()
  await userEvent.click(question.getByRole('button', { name: 'Lock login' }))
  expect(await question.findByText('Somebody changed this login meanwhile.')).toBeTruthy()
  await waitFor(() => {
    expect(server.mock.calls.filter(([url]) => url === `${USERS}/u-nadia`).length).toBeGreaterThan(1)
  })
  await userEvent.click(question.getByRole('button', { name: /Lock login$/ }))
  await waitFor(() => {
    expect(versions()).toEqual(['"v1"', '"v2"'])
  })
})

test('a login that is opened again shows the roles of now and no forgotten ticks', async () => {
  const router = open('/console/users?open=u-nadia')
  await userEvent.click(await screen.findByRole('checkbox', { name: /^Billing operator/ }))
  await act(() => router.navigate('/console/users'))
  await waitFor(() => {
    expect(screen.queryByRole('checkbox', { hidden: true })).toBeNull()
  })
  answers[`GET ${USERS}/u-nadia`] = [200, { version: 'v1', user: NADIA, roles: ['auditor'] }]
  await act(() => router.navigate('/console/users?open=u-nadia'))
  await waitFor(() => {
    expect(screen.getAllByRole<HTMLInputElement>('checkbox', { checked: true }).map((box) => box.value)).toEqual(['auditor'])
  })
})

test('a person without any role is refused before it is sent', async () => {
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  await userEvent.click(await drawer.findByRole('checkbox', { name: /^Agent Serves/ }))
  await userEvent.click(drawer.getByRole('button', { name: 'Save roles' }))
  expect(await drawer.findByText('Give at least one role.')).toBeTruthy()
  expect(sent('PATCH')).toEqual([])
})

test('a login is locked after a confirmation, and the list shows it', async () => {
  const locked = { ...NADIA, enabled: false }
  answers[`PATCH ${USERS}/u-nadia`] = [200, { version: 'v1', user: locked, roles: ['agent'] }]
  open('/console/users?open=u-nadia')
  await userEvent.click(await screen.findByRole('button', { name: 'Lock login' }))
  expect(sent('PATCH')).toEqual([])
  answers[`GET ${USERS}`] = [200, { items: [locked, OTTO] }]
  const question = theQuestion()
  expect(question.getByText('Nadia Brook is signed out everywhere at once and cannot sign in again until the login is unlocked.')).toBeTruthy()
  await userEvent.click(question.getByRole('button', { name: 'Lock login' }))
  expect(await screen.findByRole('button', { name: 'Unlock login' })).toBeTruthy()
  expect(sent('PATCH')).toEqual([[`${USERS}/u-nadia`, { enabled: false }]])
  await waitFor(() => {
    expect(screen.getByRole('row', { name: /Nadia Brook/, hidden: true }).textContent).toContain('locked')
  })
})

test('a refused lock says why and leaves the login open', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [409, { status: 409, detail: 'This is the last login that can manage users. Give the role first.' }]
  open('/console/users?open=u-nadia')
  await userEvent.click(await screen.findByRole('button', { name: 'Lock login' }))
  const question = theQuestion()
  await userEvent.click(question.getByRole('button', { name: 'Lock login' }))
  expect(await question.findByText('This is the last login that can manage users. Give the role first.')).toBeTruthy()
})

test('a locked login is unlocked with one click', async () => {
  answers[`PATCH ${USERS}/u-otto`] = [200, { version: 'v1', user: { ...OTTO, enabled: true }, roles: ['agent-supervisor'] }]
  open('/console/users?open=u-otto')
  await userEvent.click(await screen.findByRole('button', { name: 'Unlock login' }))
  expect(await screen.findByRole('button', { name: 'Lock login' })).toBeTruthy()
  expect(sent('PATCH')).toEqual([[`${USERS}/u-otto`, { enabled: true }]])
})

test('an unlock that fails is not shown as done', async () => {
  answers[`PATCH ${USERS}/u-otto`] = [503, { status: 503, detail: 'The login service does not answer. Try again in a moment.' }]
  open('/console/users?open=u-otto')
  await userEvent.click(await screen.findByRole('button', { name: 'Unlock login' }))
  expect(await screen.findByText('Still locked. The login service does not answer. Try again in a moment.')).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Unlock login' })).toBeTruthy()
})

test('a new name is saved alone, and the list shows it', async () => {
  const renamed = { ...NADIA, lastName: "O'Hara" }
  answers[`PATCH ${USERS}/u-nadia`] = [200, { version: 'v2', user: renamed, roles: ['agent'] }]
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  const last = await drawer.findByLabelText<HTMLInputElement>('Last name')
  expect(last.value).toBe('Brook')
  await userEvent.clear(last)
  await userEvent.click(drawer.getByRole('button', { name: 'Save name' }))
  expect(await drawer.findByText('Write the last name.')).toBeTruthy()
  expect(sent('PATCH')).toEqual([])
  answers[`GET ${USERS}`] = [200, { items: [renamed, OTTO] }]
  await userEvent.type(last, "O'Hara")
  await userEvent.click(drawer.getByRole('button', { name: 'Save name' }))
  expect(await drawer.findByText('Name saved.')).toBeTruthy()
  expect(sent('PATCH')).toEqual([[`${USERS}/u-nadia`, { firstName: 'Nadia', lastName: "O'Hara" }]])
  expect(await screen.findByRole('row', { name: /Nadia O'Hara/, hidden: true })).toBeTruthy()
})

test('a name that somebody else changed meanwhile is shown before it can be overwritten', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [412, { status: 412, detail: 'Somebody changed this login meanwhile.' }]
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  await userEvent.type(await drawer.findByLabelText('First name'), 'x')
  answers[`GET ${USERS}/u-nadia`] = [200, { version: 'v2', user: { ...NADIA, firstName: 'Nadja' }, roles: ['agent'] }]
  await userEvent.click(drawer.getByRole('button', { name: 'Save name' }))
  await userEvent.click(await drawer.findByRole('button', { name: /newer/i }))
  await waitFor(() => {
    expect(drawer.getByLabelText<HTMLInputElement>('First name').value).toBe('Nadja')
  })
})

test('loading a newer name brings the newer roles too, so an old role is not given back', async () => {
  answers[`PATCH ${USERS}/u-nadia`] = [412, { status: 412, detail: 'Somebody changed this login meanwhile.' }]
  open('/console/users?open=u-nadia')
  const drawer = within(await screen.findByRole('dialog'))
  await userEvent.type(await drawer.findByLabelText('First name'), 'x')
  answers[`GET ${USERS}/u-nadia`] = [200, { version: 'v2', user: NADIA, roles: ['auditor'] }]
  await userEvent.click(drawer.getByRole('button', { name: 'Save name' }))
  await userEvent.click(await drawer.findByRole('button', { name: /newer/i }))
  await waitFor(() => {
    expect(drawer.getByRole<HTMLInputElement>('checkbox', { name: /^Auditor/ }).checked).toBe(true)
  })
  expect(drawer.getByRole<HTMLInputElement>('checkbox', { name: /^Agent Serves/ }).checked).toBe(false)
})

test('a person whose roles cannot be read gets no form', async () => {
  answers[`GET ${USERS}/u-nadia`] = [404, { status: 404, detail: 'There is no such login.' }]
  open('/console/users?open=u-nadia')
  expect(await screen.findByText('There is no such login.')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save roles' })).toBeNull()
})

async function fill({ username = 'ida.berg', role = /^Agent Serves/ } = {}) {
  await userEvent.type(await screen.findByLabelText('First name'), 'Ida')
  await userEvent.type(screen.getByLabelText('Last name'), 'Berg')
  await userEvent.type(screen.getByLabelText('Username'), username)
  await userEvent.click(screen.getByRole('checkbox', { name: role }))
  await userEvent.click(screen.getByRole('button', { name: 'Create login' }))
}

test('a new login shows its password once', async () => {
  answers[`POST ${USERS}`] = [201, { id: 'u-ida', password: 'Kf7mQ2wR9tXc4LhN8vBz' }]
  const router = open('/console/users')
  await userEvent.click(await screen.findByRole('link', { name: 'Add a login' }))
  await fill()
  expect(await screen.findByText('Kf7mQ2wR9tXc4LhN8vBz')).toBeTruthy()
  expect(screen.getByRole('heading', { level: 1, name: 'Login created' })).toBeTruthy()
  expect(sent('POST')).toEqual([[USERS, { firstName: 'Ida', lastName: 'Berg', username: 'ida.berg', roles: ['agent'] }]])
  expect(router.state.location.search).toBe('')
  expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('Kf7mQ2wR9tXc4LhN8vBz')

  await userEvent.click(screen.getByRole('button', { name: 'Create another login' }))
  expect(screen.getByLabelText<HTMLInputElement>('Username').value).toBe('')
  expect(screen.queryByText('Kf7mQ2wR9tXc4LhN8vBz')).toBeNull()
})

test('the list is read again after a login was made', async () => {
  answers[`POST ${USERS}`] = [201, { id: 'u-ida', password: 'Kf7mQ2wR9tXc4LhN8vBz' }]
  open('/console/users')
  await screen.findByRole('row', { name: /Nadia Brook/ })
  await userEvent.click(screen.getByRole('link', { name: 'Add a login' }))
  await fill()
  await screen.findByText('Kf7mQ2wR9tXc4LhN8vBz')
  answers[`GET ${USERS}`] = [200, { items: [{ ...NADIA, id: 'u-ida', firstName: 'Ida', lastName: 'Berg' }] }]
  await userEvent.click(screen.getByRole('link', { name: 'Back to staff logins' }))
  expect(await screen.findByRole('row', { name: /Ida Berg/ })).toBeTruthy()
})

test('a username that is taken keeps what was typed', async () => {
  answers[`POST ${USERS}`] = [409, { status: 409, detail: 'Somebody has this username already.' }]
  open('/console/users/new')
  await fill()
  expect(await screen.findByText('Somebody has this username already.')).toBeTruthy()
  expect(screen.getByLabelText<HTMLInputElement>('Username').value).toBe('ida.berg')
})

test.each(['Ida', 'id', 'ida..berg', 'ida berg', 'x'.repeat(41)])('the username "%s" is refused under the field', async (username) => {
  open('/console/users/new')
  await fill({ username })
  expect(await screen.findByText('Use 3 to 40 small letters and digits, with single dots or hyphens between.')).toBeTruthy()
  expect(sent('POST')).toEqual([])
})

test('an empty form names every missing value and sends nothing', async () => {
  open('/console/users/new')
  await userEvent.click(await screen.findByRole('button', { name: 'Create login' }))
  expect(await screen.findByText('Write the first name.')).toBeTruthy()
  expect(screen.getByText('Write the last name.')).toBeTruthy()
  expect(screen.getByText('Give at least one role.')).toBeTruthy()
  expect(sent('POST')).toEqual([])
})
