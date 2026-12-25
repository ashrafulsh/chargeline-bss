import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Account, Customer } from '../generated/commerce'
import { AMIR, NADIA, OTTO } from '../session/testing'
import { isAdult } from './words'

const CUSTOMERS = '/api/commerce/v1/customers'
const MATCH = { id: 'c-9', name: 'Mira Thorn', kind: 'INDIVIDUAL', state: 'ACTIVE', by: 'EMAIL' }
const LOOKUPS = '/api/commerce/v1/customer-lookups'
const MIRA_ENTRY = { id: 'c-1', kind: 'INDIVIDUAL', name: 'Mira Thorne', state: 'ACTIVE', account: 'LK-200001', accounts: 1 }
const BRACKWATER = { id: 'c-2', kind: 'ORGANISATION', name: 'Brackwater Logistics GmbH', state: 'ACTIVE', account: 'LK-700001', accounts: 3 }

const ACCOUNT: Account = {
  id: 'a-1',
  customerId: 'c-1',
  version: '4',
  number: 'LK-200001',
  kind: 'POSTPAID',
  currency: 'EUR',
  zone: 'Europe/Berlin',
  cycleDay: 1,
  paymentTermsDays: 14,
  creditLimit: '200.00',
  segment: 'CONSUMER',
  risk: 'LOW',
  state: 'OPEN',
  openedAt: '2026-10-01T08:00:00Z',
}

const MIRA: Customer = {
  id: 'c-1',
  version: '7',
  kind: 'INDIVIDUAL',
  name: 'Mira Thorne',
  segment: 'CONSUMER',
  state: 'ACTIVE',
  birthDate: 'HIDDEN',
  document: 'HIDDEN',
  contacts: [
    { id: 'k-1', kind: 'EMAIL', shown: 'm…@example.com', unreadable: false, primary: true },
    { id: 'k-2', kind: 'PHONE', shown: '+999…21', unreadable: false, primary: true },
    { id: 'k-3', kind: 'PHONE', shown: '+999…44', unreadable: false, primary: false },
  ],
  accounts: [ACCOUNT],
  createdAt: '2026-10-01T08:00:00Z',
}

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function open(address: string) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

function sent(method: string) {
  return server.mock.calls
    .filter(([, options]) => options?.method === method)
    .map(([url, options]) => ({
      url,
      body: options?.body ? (JSON.parse(options.body as string) as unknown) : undefined,
      tag: new Headers(options?.headers).get('If-Match'),
      key: new Headers(options?.headers).get('Idempotency-Key'),
    }))
}

function asked() {
  return server.mock.calls.map(([url]) => url as string)
}

const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }))

async function theQuestion(title: string) {
  return within((await screen.findByText(title)).closest<HTMLElement>('[role=dialog]') as HTMLElement)
}

async function choose(field: HTMLElement, option: string) {
  await userEvent.click(field)
  await userEvent.click(await screen.findByText(option, { selector: '.ant-select-item-option-content' }))
}

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, AMIR],
    [`GET ${CUSTOMERS}`]: [200, { items: [BRACKWATER, MIRA_ENTRY] }],
    [`GET ${CUSTOMERS}/c-1`]: [200, MIRA],
  }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    const body = status === 204 ? null : JSON.stringify(content)
    return Promise.resolve(new Response(body, { status, headers: body === null ? {} : { 'content-type': 'application/json' } }))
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

test('the list names the account and leads to the customer', async () => {
  open('/console/customers')
  const mira = await screen.findByRole('row', { name: /Mira Thorne/ })
  expect(mira.textContent).toMatch(/Person.*LK-200001.*Active/)
  expect(screen.getByRole('row', { name: /Brackwater/ }).textContent).toMatch(/LK-700001 and 2 more/)
  await userEvent.click(within(mira).getByRole('link', { name: 'Mira Thorne' }))
  expect(await screen.findByRole('heading', { level: 1, name: 'Mira Thorne' })).toBeTruthy()
})

test('a search for a name asks the server and stays out of the browser address', async () => {
  answers[`GET ${CUSTOMERS}?q=mir`] = [200, { items: [MIRA_ENTRY] }]
  const router = open('/console/customers')
  await screen.findByRole('row', { name: /Brackwater/ })
  await userEvent.type(screen.getByLabelText('Name, account number or email address'), 'mir')
  await waitFor(() => {
    expect(screen.queryByRole('row', { name: /Brackwater/ })).toBeNull()
  })
  expect(await screen.findByRole('row', { name: /Mira Thorne/ })).toBeTruthy()
  expect(router.state.location.search).toBe('')
})

test('a whole email address is sent in the body and never in an address', async () => {
  answers[`POST ${LOOKUPS}`] = [200, { items: [{ id: 'c-1', kind: 'INDIVIDUAL', name: 'Mira Thorne', state: 'ACTIVE' }] }]
  open('/console/customers')
  const search = await screen.findByLabelText('Name, account number or email address')
  await userEvent.type(search, 'mira@')
  expect(await screen.findByText('Write the whole email address')).toBeTruthy()
  expect(sent('POST')).toEqual([])
  await userEvent.type(search, 'example.com')
  expect(await screen.findByRole('row', { name: /Mira Thorne/ })).toBeTruthy()
  expect(screen.queryByRole('columnheader', { name: 'Account' })).toBeNull()
  expect(sent('POST').at(-1)).toMatchObject({ url: LOOKUPS, body: { email: 'mira@example.com' } })
  expect(asked().filter((url) => /@|%40/.test(url))).toEqual([])
})

test('a person who only reads gets no button', async () => {
  answers['GET /auth/me'] = [200, { ...NADIA, permissions: ['customer.read'] }]
  open('/console/customers/c-1')
  expect(await screen.findByText('Identity document')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Accounts' }))
  expect(await screen.findByText('On the 1st')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Contacts' }))
  expect(await screen.findByText('m…@example.com')).toBeTruthy()
  for (const name of [/show/i, /edit/i, /close/i, /change/i, /delete/i, /add/i, /new/i, /use first/i]) {
    expect(screen.queryByRole('button', { name })).toBeNull()
  }
})

async function writeTheFirstStep() {
  await userEvent.type(await screen.findByLabelText('Name'), 'Mira Thorne')
  await userEvent.type(screen.getByLabelText('Birth date'), '1991-04-12')
  await press('Continue')
  await userEvent.type(await screen.findByLabelText('Email address'), 'mira@example.com')
  await press('Continue')
  await screen.findByLabelText('Credit limit')
}

test('a new customer is made in three steps with an account', async () => {
  answers[`POST ${CUSTOMERS}`] = [201, MIRA]
  const router = open('/console/customers/new')
  await writeTheFirstStep()
  expect(screen.getByText('Account', { selector: 'li' }).getAttribute('aria-current')).toBe('step')
  expect(sent('POST')).toEqual([])
  await press('Create customer')
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/customers/c-1')
  })
  const [create] = sent('POST')
  expect(create?.body).toEqual({
    kind: 'INDIVIDUAL',
    name: 'Mira Thorne',
    segment: 'CONSUMER',
    birthDate: '1991-04-12',
    contacts: [{ kind: 'EMAIL', value: 'mira@example.com' }],
    account: { kind: 'POSTPAID', cycleDay: 1 },
  })
  expect(create?.key).toMatch(/^[0-9a-f-]{36}$/)
})

test('a fault of the server opens the step with its field', async () => {
  answers[`POST ${CUSTOMERS}`] = [422, { status: 422, detail: 'Not accepted.', errors: [{ pointer: '/contacts/0/value', detail: 'No such address.' }] }]
  open('/console/customers/new')
  await writeTheFirstStep()
  await press('Create customer')
  expect(await screen.findByText('No such address.')).toBeTruthy()
  expect(screen.getByText('Contact', { selector: 'li' }).getAttribute('aria-current')).toBe('step')
  expect(document.activeElement).toBe(screen.getByLabelText('Email address'))
})

test('somebody who looks known is shown first, and only a tick creates a second one', async () => {
  answers[`POST ${CUSTOMERS}`] = [
    409,
    { status: 409, detail: 'Somebody like this is known.', matches: [MATCH] },
  ]
  open('/console/customers/new')
  await writeTheFirstStep()
  await press('Create customer')
  const known = within(await screen.findByRole('region', { name: 'Customers who look the same' }))
  expect(known.getByRole('link', { name: 'Mira Thorn' }).getAttribute('href')).toBe('/console/customers/c-9')
  expect(known.getByText('Has the same email address.')).toBeTruthy()
  const terms = screen.getByLabelText('Period begins on day')
  expect(known.getByRole('checkbox').compareDocumentPosition(terms)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  await userEvent.click(known.getByRole('checkbox'))
  answers[`POST ${CUSTOMERS}`] = [201, MIRA]
  await press('Create customer')
  await screen.findByRole('heading', { level: 1, name: 'Mira Thorne' })
  const [first, second] = sent('POST')
  expect(first?.body).not.toHaveProperty('knownAnyway')
  expect(second?.body).toHaveProperty('knownAnyway', true)
  expect(second?.key).not.toBe(first?.key)
})

test('a tick for one match does not count for the next one', async () => {
  const alike = (name: string): Answer => [409, { status: 409, detail: 'Somebody like this is known.', matches: [{ ...MATCH, name }] }]
  answers[`POST ${CUSTOMERS}`] = alike('Mira Thorn')
  open('/console/customers/new')
  await writeTheFirstStep()
  await press('Create customer')
  await userEvent.click(await screen.findByRole('checkbox'))
  await press('Back')
  await userEvent.type(await screen.findByLabelText('Email address'), '.org')
  await press('Continue')
  answers[`POST ${CUSTOMERS}`] = alike('Somebody Else')
  await press('Create customer')
  expect(await screen.findByRole('link', { name: 'Somebody Else' })).toBeTruthy()
  expect(screen.getByRole<HTMLInputElement>('checkbox').checked).toBe(false)
  expect(sent('POST').at(-1)?.body).not.toHaveProperty('knownAnyway')
})

test('somebody born on 29 February is 18 on 28 February', () => {
  expect(isAdult('2008-02-29', '2026-02-27')).toBe(false)
  expect(isAdult('2008-02-29', '2026-02-28')).toBe(true)
})

test('an address is looked up again after a customer got it', async () => {
  answers[`POST ${LOOKUPS}`] = [200, { items: [] }]
  const router = open('/console/customers')
  await userEvent.type(await screen.findByLabelText('Name, account number or email address'), 'mira@example.com')
  await waitFor(() => {
    expect(sent('POST')).toHaveLength(1)
  })
  await act(() => router.navigate('/console/customers/c-1'))
  await screen.findByRole('heading', { level: 1, name: 'Mira Thorne' })
  await act(() => router.navigate(-1))
  await waitFor(() => {
    expect(sent('POST')).toHaveLength(2)
  })
})

test('only organisations are offered as the one above, and an unchanged one is not sent', async () => {
  const harbour = { ...MIRA, kind: 'ORGANISATION', name: 'Harbour', segment: 'BUSINESS', birthDate: undefined, parent: { id: 'c-2', name: 'Brackwater' } }
  answers[`GET ${CUSTOMERS}/c-1`] = [200, harbour]
  answers[`GET ${CUSTOMERS}?kind=ORGANISATION&limit=50`] = [200, { items: [BRACKWATER, { ...BRACKWATER, id: 'c-3', name: 'Quayside' }] }]
  answers[`PATCH ${CUSTOMERS}/c-1`] = [200, harbour]
  open('/console/customers/c-1')
  await press('Edit customer')
  expect(asked().filter((url) => url.includes('kind='))).toEqual([])
  await userEvent.click(screen.getByLabelText('Belongs to'))
  expect(await screen.findByTitle('Quayside')).toBeTruthy()
  await press('Save customer')
  await waitFor(() => {
    expect(sent('PATCH')[0]?.body).toEqual({ name: 'Harbour' })
  })
})

test('a person below 18 gets no postpaid account', async () => {
  open('/console/customers/new')
  await userEvent.type(await screen.findByLabelText('Name'), 'Kim Young')
  await userEvent.type(screen.getByLabelText('Birth date'), `${String(new Date().getFullYear() - 10)}-01-01`)
  await press('Continue')
  await press('Continue')
  await press('Create customer')
  expect(await screen.findByText(/at least 18 years ago/)).toBeTruthy()
  expect(sent('POST')).toEqual([])
})

test('a private value is shown for a reason and can be hidden again', async () => {
  answers['GET /auth/me'] = [200, OTTO]
  answers[`POST ${CUSTOMERS}/c-1/reveal`] = [200, { value: '1991-04-12' }]
  open('/console/customers/c-1')
  await press('Show birth date')
  const question = await theQuestion('Show: birth date')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'Show' })
  expect(confirm.disabled).toBe(true)
  await choose(question.getByLabelText('Reason'), 'Identity check')
  await userEvent.click(confirm)
  expect(await screen.findByText('1991-04-12')).toBeTruthy()
  expect(sent('POST')).toMatchObject([{ url: `${CUSTOMERS}/c-1/reveal`, body: { field: 'BIRTH_DATE', reason: 'IDENTITY_CHECK' } }])
  const hide = screen.getByRole('button', { name: 'Hide birth date' })
  await waitFor(() => {
    expect(document.activeElement).toBe(hide)
  })
  await userEvent.click(hide)
  expect(screen.queryByText('1991-04-12')).toBeNull()
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Show birth date' }))

  await press('Show birth date')
  const again = await theQuestion('Show: birth date')
  expect(again.getByText('Choose a reason')).toBeTruthy()
  expect(again.getByRole<HTMLButtonElement>('button', { name: 'Show' }).disabled).toBe(true)
})

test('a value that cannot be read says so and the rest of the page works', async () => {
  answers['GET /auth/me'] = [200, OTTO]
  answers[`GET ${CUSTOMERS}/c-1`] = [200, { ...MIRA, birthDate: 'UNREADABLE', contacts: [{ id: 'k-1', kind: 'EMAIL', unreadable: true, primary: true }] }]
  open('/console/customers/c-1')
  expect(await screen.findByText('Cannot be read')).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Show document number' })).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Contacts' }))
  expect(await screen.findByText('Cannot be read')).toBeTruthy()
})

test('an edit sends only what was written, with the version that was read', async () => {
  answers[`PATCH ${CUSTOMERS}/c-1`] = [200, { ...MIRA, name: 'Mira Thorne-Vale', version: '8' }]
  open('/console/customers/c-1')
  await press('Edit customer')
  expect(screen.getAllByText(/One is stored\. It stays unless you write another\./)).toHaveLength(2)
  await userEvent.type(screen.getByLabelText('Name'), '-Vale')
  await press('Save customer')
  expect(await screen.findByRole('heading', { level: 1, name: 'Mira Thorne-Vale' })).toBeTruthy()
  expect(sent('PATCH')).toMatchObject([{ url: `${CUSTOMERS}/c-1`, tag: '"7"', body: { name: 'Mira Thorne-Vale', segment: 'CONSUMER' } }])
})

test('an organisation leaves the one above it', async () => {
  const harbour = {
    ...MIRA,
    kind: 'ORGANISATION',
    name: 'Harbour Services',
    segment: 'BUSINESS',
    birthDate: undefined,
    parent: { id: 'c-2', name: 'Brackwater' },
  }
  answers[`GET ${CUSTOMERS}/c-1`] = [200, harbour]
  answers[`PATCH ${CUSTOMERS}/c-1`] = [200, { ...harbour, parent: undefined }]
  open('/console/customers/c-1')
  expect((await screen.findByRole('link', { name: 'Brackwater' })).getAttribute('href')).toBe('/console/customers/c-2')
  await press('Edit customer')
  await userEvent.click(document.querySelector('.ant-select-clear') as Element)
  await press('Save customer')
  await waitFor(() => {
    expect(sent('PATCH')[0]?.body).toEqual({ name: 'Harbour Services', remove: ['PARENT'] })
  })
})

test('a customer with an open account cannot be closed yet', async () => {
  open('/console/customers/c-1')
  await press('Close customer')
  const question = await theQuestion('Close customer: Mira Thorne')
  expect(question.getByText(/Close every account of this customer first/)).toBeTruthy()
  expect(question.getByRole<HTMLButtonElement>('button', { name: 'Close customer' }).disabled).toBe(true)
})

test('personal data is erased only with a reason and the typed name', async () => {
  answers['GET /auth/me'] = [200, OTTO]
  answers[`GET ${CUSTOMERS}/c-1`] = [200, { ...MIRA, state: 'CLOSED', accounts: [{ ...ACCOUNT, state: 'CLOSED' }] }]
  answers[`POST ${CUSTOMERS}/c-1/erasure`] = [204, undefined]
  open('/console/customers/c-1')
  await press('Erase personal data')
  const question = await theQuestion('Erase personal data: Mira Thorne')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'Erase personal data' })
  await choose(question.getByLabelText('Reason'), 'Retention time ended')
  await userEvent.type(question.getByLabelText('Type the name of the customer'), 'Mira Thorn')
  expect(confirm.disabled).toBe(true)
  await userEvent.type(question.getByLabelText('Type the name of the customer'), 'e')
  answers[`GET ${CUSTOMERS}/c-1`] = [
    200,
    {
      ...MIRA,
      name: 'Erased customer',
      state: 'CLOSED',
      accounts: [],
      contacts: [],
      birthDate: undefined,
      document: undefined,
      erasedAt: '2026-12-24T10:00:00Z',
    },
  ]
  await userEvent.click(confirm)
  expect(await screen.findByRole('heading', { level: 1, name: 'Erased customer' })).toBeTruthy()
  expect(sent('POST')).toMatchObject([{ body: { reason: 'RETENTION_ENDED', displayName: 'Mira Thorne' } }])
  expect(screen.queryByRole('button', { name: 'Erase personal data' })).toBeNull()
  expect(screen.getByText('Personal data erased')).toBeTruthy()
})

test('terms change with the version of the account, and the waiting day is told', async () => {
  answers['PATCH /api/commerce/v1/accounts/a-1'] = [200, ACCOUNT]
  open('/console/customers/c-1?tab=accounts')
  await press('Change terms')
  const day = screen.getByLabelText('Period begins on day')
  await userEvent.clear(day)
  await userEvent.type(day, '32')
  await press('Save terms')
  expect(await screen.findByText('Give a day from 1 to 31.')).toBeTruthy()
  await userEvent.clear(day)
  await userEvent.type(day, '15')
  answers[`GET ${CUSTOMERS}/c-1`] = [200, { ...MIRA, accounts: [{ ...ACCOUNT, version: '5', nextCycleDay: 15, nextCycleFrom: '2027-01-01' }] }]
  await press('Save terms')
  expect(await screen.findByText(/On the 1st, from .*2027 on the 15th/)).toBeTruthy()
  expect(sent('PATCH')).toMatchObject([{ tag: '"4"', body: { cycleDay: 15, paymentTermsDays: 14, creditLimit: '200.00', segment: 'CONSUMER', risk: 'LOW' } }])
})

test('only a supervisor raises a credit limit', async () => {
  answers['PATCH /api/commerce/v1/accounts/a-1'] = [200, ACCOUNT]
  open('/console/customers/c-1?tab=accounts')
  await press('Change terms')
  const limit = screen.getByLabelText('Credit limit')
  expect(screen.getByText('Only a supervisor can raise it.')).toBeTruthy()
  await userEvent.clear(limit)
  await userEvent.type(limit, '200.01')
  await press('Save terms')
  expect(await screen.findByText('More than 200.00 needs a supervisor.')).toBeTruthy()
  expect(sent('PATCH')).toEqual([])
  await userEvent.clear(limit)
  await userEvent.type(limit, '150')
  await press('Save terms')
  await waitFor(() => {
    expect(sent('PATCH')).toMatchObject([{ body: { creditLimit: '150' } }])
  })
})

test('a supervisor raises a credit limit', async () => {
  answers['GET /auth/me'] = [200, { ...OTTO, permissions: [...OTTO.permissions, 'order.credit.release'] }]
  answers['PATCH /api/commerce/v1/accounts/a-1'] = [200, ACCOUNT]
  open('/console/customers/c-1?tab=accounts')
  await press('Change terms')
  const limit = screen.getByLabelText('Credit limit')
  expect(screen.queryByText('Only a supervisor can raise it.')).toBeNull()
  await userEvent.clear(limit)
  await userEvent.type(limit, '5000')
  await press('Save terms')
  await waitFor(() => {
    expect(sent('PATCH')).toMatchObject([{ body: { creditLimit: '5000' } }])
  })
})

test('an account goes to its final bill after a question', async () => {
  answers['PATCH /api/commerce/v1/accounts/a-1'] = [200, ACCOUNT]
  open('/console/customers/c-1?tab=accounts')
  await press('Start final billing')
  const question = await theQuestion('Start final billing: LK-200001')
  answers[`GET ${CUSTOMERS}/c-1`] = [200, { ...MIRA, accounts: [{ ...ACCOUNT, version: '5', state: 'FINAL_BILLING' }] }]
  await userEvent.click(question.getByRole('button', { name: 'Start final billing' }))
  expect(await screen.findByRole('button', { name: 'Open again' })).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Close account' })).toBeTruthy()
  expect(sent('PATCH')).toMatchObject([{ tag: '"4"', body: { state: 'FINAL_BILLING' } }])
})

test('a second account is opened and shown', async () => {
  const second = { ...ACCOUNT, id: 'a-2', number: 'LK-200002', kind: 'PREPAID' }
  answers[`POST ${CUSTOMERS}/c-1/accounts`] = [201, second]
  const router = open('/console/customers/c-1?tab=accounts')
  await press('New account')
  await userEvent.click(await screen.findByRole('radio', { name: /^Prepaid/ }))
  expect(screen.queryByLabelText('Credit limit')).toBeNull()
  answers[`GET ${CUSTOMERS}/c-1`] = [200, { ...MIRA, accounts: [ACCOUNT, second] }]
  await press('Open account')
  expect(await screen.findByRole('region', { name: 'Account LK-200002' })).toBeTruthy()
  expect(router.state.location.search).toContain('account=a-2')
  expect(sent('POST')).toMatchObject([{ body: { kind: 'PREPAID', cycleDay: 1 } }])
})

test('contacts are added, put first and deleted', async () => {
  const pointsAt = (id: string) => `${CUSTOMERS}/c-1/contacts/${id}`
  answers[`POST ${CUSTOMERS}/c-1/contacts`] = [201, MIRA]
  answers[`PUT ${pointsAt('k-3')}/primary`] = [200, MIRA]
  answers[`DELETE ${pointsAt('k-3')}`] = [204, undefined]
  open('/console/customers/c-1?tab=contacts')
  await press('Use first: phone number +999…44')
  expect(screen.queryByRole('button', { name: 'Delete phone number +999…21' })).toBeNull()
  await press('Delete phone number +999…44')
  await userEvent.click((await theQuestion('Delete: phone number +999…44')).getByRole('button', { name: 'Delete' }))
  await waitFor(() => {
    expect(sent('DELETE')).toHaveLength(1)
  })
  await press('Add contact')
  await userEvent.type(await screen.findByLabelText('Email address'), 'second@example.com')
  await userEvent.click(screen.getAllByRole('button', { name: 'Add contact' }).at(-1) as HTMLElement)
  await waitFor(() => {
    expect(sent('POST')).toMatchObject([{ body: { kind: 'EMAIL', value: 'second@example.com' } }])
  })
})
