import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Subscription } from '../generated/commerce'
import { AMIR, NADIA } from '../session/testing'

const API = '/api/commerce/v1'
const LINE = `${API}/subscriptions/s-1`
const OFFERS = `${API}/sellable-offerings?channel=STAFF&segment=CONSUMER&limit=100`
const AGENT = { ...AMIR, permissions: [...AMIR.permissions, 'order.create', 'subscription.change'] }
const SUPERVISOR = { ...AGENT, permissions: [...AGENT.permissions, 'subscription.fraud-suspend'] }
const STOCKIST = { ...NADIA, permissions: ['order.create', 'resource.import'] }

const MIRAS: Subscription = {
  id: 's-1',
  version: '3',
  state: 'ACTIVE',
  reasons: [],
  restriction: 'NONE',
  applying: false,
  openOrders: [],
  number: '+9995550100',
  iccid: '899990000000000017',
  account: {
    id: 'a-1',
    number: 'LK-100001',
    kind: 'POSTPAID',
    segment: 'CONSUMER',
    zone: 'Europe/Berlin',
    state: 'OPEN',
    nextCycleStart: '2027-02-01',
  },
  customer: { id: 'c-1', name: 'Mira Thorne' },
  activatedAt: '2027-01-10T08:00:00Z',
  items: [
    { id: 'i-1', role: 'MAIN', offeringVersionId: 'v-20', code: 'LK-POST-20', kind: 'POSTPAID', name: 'Field 20', from: '2027-01-10T08:00:00Z' },
    {
      id: 'i-2',
      role: 'ADDON',
      offeringVersionId: 'v-5g',
      code: 'LK-ADD-5G',
      kind: 'ADDON',
      name: 'Extra 5 GiB',
      from: '2027-01-12T08:00:00Z',
      to: '2027-01-31T23:00:00Z',
    },
  ],
  history: [
    { version: 3, from: 'PENDING_ACTIVE', to: 'ACTIVE', action: 'ACTIVATE', actor: 'nadia.agent', at: '2027-01-10T08:00:00Z' },
    { version: 2, from: 'CREATED', to: 'PENDING_ACTIVE', action: 'ACCEPT', at: '2027-01-10T08:00:00Z' },
  ],
  actions: ['SUSPEND', 'CHANGE_OFFER', 'TERMINATE'],
}

const offer = (versionId: string, code: string, kind: string, name: string, more: object = {}) => ({
  versionId,
  offeringId: code,
  code,
  kind,
  number: 1,
  terms: { name, requiresCodes: [] },
  monthlyPrice: { net: '29.17', gross: '35.00' },
  ...more,
})

const ON_SALE = {
  currency: 'EUR',
  items: [
    offer('v-20', 'LK-POST-20', 'POSTPAID', 'Field 20'),
    offer('v-35', 'LK-POST-35', 'POSTPAID', 'Field 35'),
    offer('v-bb', 'LK-BB-250', 'BROADBAND', 'Fibre 250'),
    offer('v-5g', 'LK-ADD-5G', 'ADDON', 'Extra 5 GiB', { terms: { name: 'Extra 5 GiB', requiresCodes: ['LK-POST-20'] } }),
    offer('v-9g', 'LK-ADD-9G', 'ADDON', 'Extra 9 GiB', { terms: { name: 'Extra 9 GiB', requiresCodes: ['LK-POST-35'] } }),
  ],
}

const PATIENT = { timeout: 4_000 }

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function open(address: string) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

function sent() {
  return server.mock.calls
    .filter(([, options]) => options?.method === 'POST')
    .map(([url, options]) => {
      const headers = new Headers(options?.headers)
      return { url, body: options?.body, tag: headers.get('If-Match'), key: headers.get('Idempotency-Key'), type: headers.get('Content-Type') }
    })
}

const asked = () => server.mock.calls.map(([url]) => url as string)

const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }))

async function theQuestion(title: string) {
  return within((await screen.findByText(title)).closest<HTMLElement>('[role=dialog]') as HTMLElement)
}

async function optionsOf(field: HTMLElement) {
  await userEvent.click(field)
  await screen.findAllByText(/EUR/, { selector: '.ant-select-item-option-content' })
  return screen.getAllByText(/./, { selector: '.ant-select-item-option-content' })
}

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, AGENT],
    [`GET ${LINE}`]: [200, MIRAS],
    [`GET ${OFFERS}`]: [200, ON_SALE],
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

test('a line the network has not caught up with says so', async () => {
  answers[`GET ${LINE}`] = [200, { ...MIRAS, applying: true }]
  open('/console/subscriptions/s-1')
  expect(await screen.findByText('being applied')).toBeTruthy()
  cleanup()
  answers[`GET ${LINE}`] = [200, MIRAS]
  open('/console/subscriptions/s-1')
  await screen.findByRole('heading', { level: 1 })
  expect(screen.queryByText('being applied')).toBeNull()
})

test('a line shows its state, its offers and who did what', async () => {
  open('/console/subscriptions/s-1')
  expect(await screen.findByRole('heading', { level: 1, name: '+9995550100' })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Mira Thorne, LK-100001' }).getAttribute('href')).toBe('/console/customers/c-1?tab=accounts&account=a-1')
  const offers = within(screen.getByRole('table', { name: 'Offers' })).getAllByRole('row')
  expect(offers.map((row) => row.textContent)).toEqual([
    'OfferFromUntil',
    expect.stringMatching(/^Extra 5 GiB.*12.*2027.*2027/),
    expect.stringMatching(/^Field 20.*10.*2027.*Open$/),
  ])
  const history = within(screen.getByRole('table', { name: 'History' })).getAllByRole('row')
  expect(history[1]?.textContent).toMatch(/^Activated.*nadia\.agent$/)
  expect(history[2]?.textContent).toMatch(/^Order accepted.*Customer$/)
})

test('only what the state and the person allow is offered', async () => {
  answers[`GET ${LINE}`] = [200, { ...MIRAS, state: 'PENDING_TERMINATE', actions: ['WITHDRAW'], terminateAt: '2027-01-20T23:00:00Z' }]
  open('/console/subscriptions/s-1')
  expect(await screen.findByRole('button', { name: 'Take back the end' })).toBeTruthy()
  for (const name of ['Change plan', 'Add an extra', 'Suspend', 'Resume', 'End line']) expect(screen.queryByRole('button', { name })).toBeNull()
  cleanup()
  answers['GET /auth/me'] = [200, { ...AGENT, permissions: ['customer.read'] }]
  open('/console/subscriptions/s-1')
  await screen.findByRole('heading', { level: 1, name: '+9995550100' })
  expect(screen.queryByRole('button', { name: 'Take back the end' })).toBeNull()
})

test('a plan changes to another offer of the same kind, now or with the next period', async () => {
  answers[`POST ${LINE}/plan-change`] = [200, { ...MIRAS, version: '4', number: '+9995550100', state: 'SUSPENDED', reasons: ['CUSTOMER'] }]
  open('/console/subscriptions/s-1')
  await press('Change plan')
  const question = await theQuestion('Change plan: +9995550100')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'Change plan' })
  const options = await optionsOf(question.getByLabelText('Offer'))
  expect(options.map(({ textContent }) => textContent)).toEqual([expect.stringMatching(/^Field 35, EUR.35\.00 a month$/)])
  await userEvent.click(options[0] as HTMLElement)
  expect(confirm.disabled).toBe(true)
  expect(question.getByText(/1 Feb 2027|Feb 1, 2027/)).toBeTruthy()
  await userEvent.click(question.getByRole('radio', { name: /^With the next period/ }))
  await userEvent.click(confirm)
  expect(await screen.findByText('Suspended because')).toBeTruthy()
  const [change] = sent()
  expect(change).toMatchObject({ url: `${LINE}/plan-change`, tag: '"3"' })
  expect(JSON.parse(change?.body as string)).toEqual({ offeringVersionId: 'v-35', when: 'NEXT_CYCLE' })
  expect(change?.key).toMatch(/^[0-9a-f-]{36}$/)
})

test('an extra is one that belongs to the running offer', async () => {
  answers[`POST ${LINE}/addons`] = [200, { ...MIRAS, version: '4' }]
  open('/console/subscriptions/s-1')
  await press('Add an extra')
  const question = await theQuestion('Add an extra: +9995550100')
  const options = await optionsOf(question.getByLabelText('Offer'))
  expect(options.map(({ textContent }) => textContent)).toEqual([expect.stringMatching(/^Extra 5 GiB/)])
  await userEvent.click(options[0] as HTMLElement)
  await userEvent.click(question.getByRole('button', { name: 'Add an extra' }))
  await waitFor(() => {
    expect(sent().map(({ body }) => JSON.parse(body as string) as unknown)).toEqual([{ offeringVersionId: 'v-5g' }])
  })
})

test('a refusal names the lines that stand in the way', async () => {
  answers[`POST ${LINE}/terminate`] = [
    422,
    { status: 422, detail: 'An offer needs another one that would not be there.', lines: [{ id: 's-2', name: '+9995550101' }] },
  ]
  open('/console/subscriptions/s-1')
  await press('End line')
  const question = await theQuestion('End line: +9995550100')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'End line' })
  expect(confirm.disabled).toBe(true)
  await userEvent.click(question.getByRole('radio', { name: /^Now/ }))
  await userEvent.click(confirm)
  expect((await question.findByRole('alert')).textContent).toBe('An offer needs another one that would not be there. First change or end +9995550101.')
  expect(sent()[0]?.body).toBe('{}')
})

test('a line ends after a day that is not over yet', async () => {
  answers[`POST ${LINE}/terminate`] = [200, { ...MIRAS, state: 'PENDING_TERMINATE', actions: ['WITHDRAW'], terminateAt: '2099-01-20T23:00:00Z' }]
  open('/console/subscriptions/s-1')
  await press('End line')
  const question = await theQuestion('End line: +9995550100')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'End line' })
  await userEvent.click(question.getByRole('radio', { name: /^After a day/ }))
  const day = question.getByLabelText('Last day of service')
  await userEvent.type(day, '2020-01-20')
  expect(confirm.disabled).toBe(true)
  await userEvent.clear(day)
  await userEvent.type(day, '2099-01-20')
  await userEvent.click(confirm)
  expect(await screen.findByRole('button', { name: 'Take back the end' })).toBeTruthy()
  expect(JSON.parse(sent()[0]?.body as string)).toEqual({ on: '2099-01-20' })
})

test('an older look at the line that comes back late does not hide the change', async () => {
  answers[`GET ${LINE}`] = [200, { ...MIRAS, applying: true }]
  answers[`POST ${LINE}/terminate`] = [200, { ...MIRAS, openOrders: [{ id: 'or-1', number: 'OR-1', waiting: false }] }]
  open('/console/subscriptions/s-1')
  await press('End line')
  const question = await theQuestion('End line: +9995550100')
  await userEvent.click(question.getByRole('radio', { name: /^Now/ }))
  let comeBack: (older: Response) => void = () => undefined
  const looks = server.mock.calls.length
  server.mockImplementationOnce(() => new Promise((resolve) => (comeBack = resolve)))
  await waitFor(() => {
    expect(server.mock.calls.length).toBe(looks + 1)
  }, PATIENT)

  await userEvent.click(question.getByRole('button', { name: 'End line' }))
  await waitFor(() => {
    expect(sent()).toHaveLength(1)
  })
  await waitFor(() => {
    expect(screen.queryByText('being applied')).toBeNull()
  })
  answers[`GET ${LINE}`] = [200, { ...MIRAS, version: '4', state: 'TERMINATED', actions: [] }]
  comeBack(Response.json(MIRAS))

  expect(await screen.findByText('Ended', undefined, PATIENT)).toBeTruthy()
}, 15_000)

test('each reason has its owner: nobody lifts an unpaid bill here, and fraud needs a supervisor', async () => {
  answers[`GET ${LINE}`] = [200, { ...MIRAS, state: 'SUSPENDED', reasons: ['DUNNING', 'FRAUD'], actions: ['SUSPEND', 'RESUME', 'TERMINATE'] }]
  open('/console/subscriptions/s-1')
  expect((await screen.findByText('Suspended because')).nextSibling?.textContent).toBe('Unpaid bill, Suspected fraud')
  expect(screen.queryByRole('button', { name: 'Resume' })).toBeNull()
  cleanup()
  answers['GET /auth/me'] = [200, SUPERVISOR]
  answers[`POST ${LINE}/resume`] = [200, { ...MIRAS, state: 'SUSPENDED', reasons: ['DUNNING'], actions: ['SUSPEND', 'RESUME'] }]
  open('/console/subscriptions/s-1')
  await press('Resume')
  const question = await theQuestion('Resume: +9995550100')
  expect(question.getAllByRole('radio')).toHaveLength(1)
  expect(question.getByText('The line stays suspended: unpaid bill.')).toBeTruthy()
  await userEvent.click(question.getByRole('button', { name: 'Resume' }))
  await waitFor(() => {
    expect(sent().map(({ body }) => JSON.parse(body as string) as unknown)).toEqual([{ reason: 'FRAUD' }])
  })
})

test('after a change by somebody else the page shows the newer line and the next try carries its version', async () => {
  answers[`POST ${LINE}/suspend`] = [412, { status: 412, detail: 'Somebody changed this in the meantime.' }]
  open('/console/subscriptions/s-1')
  await press('Suspend')
  const question = await theQuestion('Suspend: +9995550100')
  answers[`GET ${LINE}`] = [200, { ...MIRAS, version: '4', items: MIRAS.items.map((item) => ({ ...item, name: `New ${item.name}` })) }]
  await userEvent.click(question.getByRole('button', { name: 'Suspend' }))
  expect((await question.findByRole('alert')).textContent).toBe('Somebody changed this in the meantime.')
  expect(await screen.findByRole('rowheader', { name: 'New Field 20', hidden: true })).toBeTruthy()
  await userEvent.click(question.getByRole('button', { name: 'Suspend' }))
  await waitFor(() => {
    expect(sent().map(({ tag }) => tag)).toEqual(['"3"', '"4"'])
  })
  expect(new Set(sent().map(({ key }) => key)).size).toBe(1)
})

test('a change whose answer got lost is not made twice, and a wanted second one is', async () => {
  answers[`POST ${LINE}/suspend`] = [503, { status: 503, detail: 'No answer came back.' }]
  open('/console/subscriptions/s-1')
  await press('Suspend')
  const question = await theQuestion('Suspend: +9995550100')
  answers[`GET ${LINE}`] = [200, { ...MIRAS, version: '4' }]
  await userEvent.click(question.getByRole('button', { name: 'Suspend' }))
  await question.findByRole('alert')
  answers[`POST ${LINE}/suspend`] = [200, { ...MIRAS, version: '4' }]
  await userEvent.click(question.getByRole('button', { name: 'Suspend' }))
  await waitFor(() => {
    expect(question.queryByRole('alert')).toBeNull()
  })
  await press('Suspend')
  await userEvent.click((await theQuestion('Suspend: +9995550100')).getByRole('button', { name: 'Suspend' }))
  await waitFor(() => {
    expect(sent()).toHaveLength(3)
  })
  const [lost, again, wanted] = sent().map(({ key }) => key)
  expect(again).toBe(lost)
  expect(wanted).not.toBe(lost)
})

test('the lines of an account stand under it and lead to their page', async () => {
  const account = {
    ...MIRAS.account,
    customerId: 'c-1',
    version: '1',
    currency: 'EUR',
    cycleDay: 1,
    paymentTermsDays: 14,
    risk: 'LOW',
    openedAt: '2026-10-01T08:00:00Z',
  }
  const mira = {
    id: 'c-1',
    version: '1',
    kind: 'INDIVIDUAL',
    name: 'Mira Thorne',
    segment: 'CONSUMER',
    state: 'ACTIVE',
    contacts: [],
    accounts: [account],
    createdAt: '2026-10-01T08:00:00Z',
  }
  answers[`GET ${API}/customers/c-1`] = [200, mira]
  answers[`GET ${API}/subscriptions?accountId=a-1`] = [
    200,
    { items: [{ id: 's-1', state: 'ACTIVE', reasons: [], applying: true, number: '+9995550100', offer: 'Field 20' }] },
  ]
  open('/console/customers/c-1?tab=accounts')
  const row = await screen.findByRole('row', { name: /\+9995550100/ })
  expect(row.textContent).toMatch(/Field 20.*Active/)
  expect(row.textContent).toContain('being applied')
  await userEvent.click(within(row).getByRole('link'))
  expect(await screen.findByRole('heading', { level: 1, name: '+9995550100' })).toBeTruthy()
  cleanup()
  answers[`GET ${API}/subscriptions?accountId=a-1`] = [200, { items: [] }]
  open('/console/customers/c-1?tab=accounts')
  expect(await screen.findByText('No line yet')).toBeTruthy()
})

test('numbers are found by their last digits, and one in use leads to its line', async () => {
  const items = [
    { id: 'n-1', number: '+9995550100', state: 'ASSIGNED', subscriptionId: 's-1' },
    { id: 'n-2', number: '+9995550200', state: 'QUARANTINE', until: '2027-04-10T09:00:00Z' },
  ]
  answers[`GET ${API}/numbers`] = [200, { items }]
  answers[`GET ${API}/numbers?pattern=0200`] = [200, { items: items.slice(1) }]
  open('/console/resources/numbers')
  const used = await screen.findByRole('row', { name: /\+9995550100/ })
  expect(within(used).getByRole('link').getAttribute('href')).toBe('/console/subscriptions/s-1')
  expect(screen.getByRole('row', { name: /\+9995550200/ }).textContent).toMatch(/Resting.*10.*2027/)
  expect(screen.queryByRole('button', { name: 'Import numbers' })).toBeNull()
  const search = screen.getByLabelText('Last digits')
  await userEvent.type(search, '0')
  expect(await screen.findByText('Write at least two digits')).toBeTruthy()
  await userEvent.type(search, '2 00')
  await waitFor(() => {
    expect(screen.queryByRole('row', { name: /\+9995550100/ })).toBeNull()
  })
  expect(await screen.findByRole('row', { name: /\+9995550200/ })).toBeTruthy()
  expect(asked().filter((url) => /pattern=0(&|$)/.test(url))).toEqual([])
})

test('a file of SIM cards is sent as it is, and its faults are named by line', async () => {
  answers['GET /auth/me'] = [200, STOCKIST]
  answers[`GET ${API}/sims`] = [200, { items: [] }]
  answers[`POST ${API}/sims/import`] = [
    422,
    { status: 422, detail: 'Nothing was imported.', errors: [{ pointer: '/2', detail: 'A card number has 18 to 20 digits.' }] },
  ]
  open('/console/resources/sims')
  expect(await screen.findByText('Nothing in stock yet')).toBeTruthy()
  await press('Import SIM cards')
  const question = await theQuestion('Import SIM cards: from a CSV file')
  const confirm = question.getByRole<HTMLButtonElement>('button', { name: 'Import SIM cards' })
  expect(confirm.disabled).toBe(true)
  await userEvent.upload(question.getByLabelText('CSV file'), new File(['iccid,supi\n12,imsi-999700000000001\n'], 'cards.csv', { type: 'text/csv' }))
  await userEvent.click(confirm)
  expect((await question.findByRole('alert')).textContent).toBe('Nothing was imported.Line 2: A card number has 18 to 20 digits.')
  await userEvent.click(question.getByLabelText('CSV file'))
  expect(question.getByLabelText<HTMLInputElement>('CSV file').value).toBe('')
  expect(confirm.disabled).toBe(true)
  await userEvent.upload(
    question.getByLabelText('CSV file'),
    new File(['iccid,supi\n899990000000000001,imsi-999700000000001\n'], 'cards.csv', { type: 'text/csv' }),
  )
  answers[`POST ${API}/sims/import`] = [200, { added: 1200, known: 3 }]
  answers[`GET ${API}/sims`] = [200, { items: [{ id: 'k-1', iccid: '899990000000000001', state: 'AVAILABLE' }] }]
  await userEvent.click(confirm)
  expect(await screen.findByText('1,200 added. 3 were here already.')).toBeTruthy()
  expect(await screen.findByRole('row', { name: /899990000000000001.*Free/ })).toBeTruthy()
  await press('Import SIM cards')
  const next = await theQuestion('Import SIM cards: from a CSV file')
  expect(next.getByLabelText<HTMLInputElement>('CSV file').value).toBe('')
  expect(sent()[0]).toMatchObject({ body: 'iccid,supi\n12,imsi-999700000000001\n', type: 'text/csv' })
})

test('an extra for a prepaid line shows what the wallet has before it is ordered', async () => {
  answers['GET /auth/me'] = [200, { ...AGENT, permissions: [...AGENT.permissions, 'balance.read'] }]
  answers[`GET ${LINE}`] = [200, { ...MIRAS, account: { ...MIRAS.account, kind: 'PREPAID' } }]
  answers[`GET ${OFFERS}`] = [
    200,
    {
      currency: 'EUR',
      items: [
        offer('v-5g', 'LK-ADD-5G', 'ADDON', 'Extra 5 GiB', {
          terms: { name: 'Extra 5 GiB', requiresCodes: ['LK-POST-20'] },
          monthlyPrice: undefined,
          oneTimePrice: { net: '4.99', gross: '5.99' },
        }),
      ],
    },
  ]
  answers['GET /api/charging/v1/accounts/a-1/balances'] = [200, { currency: 'EUR', buckets: [{ id: 'b-w', kind: 'WALLET', free: '5.000000' }] }]
  open('/console/subscriptions/s-1')
  await press('Add an extra')
  const [extra] = await optionsOf(screen.getByRole('combobox', { name: 'Offer' }))
  await userEvent.click(extra as HTMLElement)
  const wallet = within(await screen.findByRole('note', { name: 'Wallet' }))
  expect(wallet.getByText(/^EUR.5\.00$/)).toBeTruthy()
  expect(wallet.getByText(/one-time price will fail/)).toBeTruthy()
})
