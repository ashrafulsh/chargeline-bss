import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { Order, OrderItem, OrderPrice, OrderTask } from '../generated/commerce'
import { AMIR } from '../session/testing'
import { columnsOf } from '../ui'
import { wishOf } from './words'

const API = '/api/commerce/v1'
const ORDER = `${API}/orders/o-1`
const AGENT = { ...AMIR, permissions: [...AMIR.permissions, 'order.create', 'order.read'] }

const ACCOUNT = {
  id: 'a-3',
  number: 'LK-100003',
  kind: 'POSTPAID',
  segment: 'CONSUMER',
  zone: 'Europe/Berlin',
  state: 'OPEN',
  nextCycleStart: '2027-02-01',
} as const

const FIELD: OrderItem = {
  id: 'i-1',
  action: 'ADD',
  state: 'DRAFT',
  offer: { offeringVersionId: 'v-35', code: 'LK-POST-35', kind: 'POSTPAID', name: 'Field 35' },
  numberId: 'n-1',
  number: '+9995550301',
  simId: 's-1',
  iccid: '899990000000000021',
  when: 'NOW',
}

const EXTRA: OrderItem = {
  ...FIELD,
  id: 'i-2',
  offer: { offeringVersionId: 'v-x', code: 'LK-POST-X', kind: 'POSTPAID', name: 'Extra line' },
  numberId: 'n-2',
  number: '+9995550302',
  simId: 's-2',
  iccid: '899990000000000039',
}

const money = (net: string, gross: string) => ({ net, gross })
const PRICE: OrderPrice = {
  rows: [
    { itemId: 'i-1', from: '2027-01-16', until: '2027-02-01', now: money('18.06', '21.67'), monthly: money('35.00', '42.00') },
    { itemId: 'i-2', from: '2027-02-01', now: money('0.00', '0.00'), monthly: money('10.00', '12.00') },
  ],
  now: money('18.06', '21.67'),
  monthly: money('45.00', '54.00'),
}

const DRAFT: Order = {
  id: 'o-1',
  version: '3',
  state: 'DRAFT',
  channel: 'STAFF',
  currency: 'EUR',
  account: ACCOUNT,
  customer: { id: 'c-3', name: 'Ilse Marten' },
  items: [FIELD, EXTRA],
  price: PRICE,
  tasks: [],
  createdAt: '2027-01-16T09:00:00Z',
}

const task = (id: string, itemId: string, kind: OrderTask['kind'], ...dependsOn: string[]): OrderTask => ({
  id,
  itemId,
  kind,
  state: dependsOn.length === 0 ? 'READY' : 'PENDING',
  dependsOn,
})

const SENT: Order = {
  ...DRAFT,
  version: '4',
  state: 'ACKNOWLEDGED',
  number: 'LK-O100012',
  submittedAt: '2027-01-16T09:02:00Z',
  tasks: [
    task('t-1', 'i-1', 'RESERVE_RESOURCES'),
    task('t-2', 'i-1', 'CREATE_SUBSCRIPTION', 't-1'),
    task('t-3', 'i-2', 'RESERVE_RESOURCES'),
    task('t-4', 'i-2', 'CREATE_SUBSCRIPTION', 't-3', 't-2'),
  ],
}

const offer = (versionId: string, code: string, kind: string, name: string, requiresCodes: string[] = []) => ({
  versionId,
  offeringId: code,
  code,
  kind,
  number: 1,
  terms: { name, requiresCodes },
  monthlyPrice: money('29.17', '35.00'),
})

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>
let first: Record<string, Answer | undefined>

function open(address: string) {
  const router = createMemoryRouter(routes, { initialEntries: [address] })
  render(<App router={router} />)
  return router
}

function sent() {
  return server.mock.calls
    .filter(([, options]) => ['POST', 'PUT'].includes(options?.method ?? ''))
    .map(([url, options]) => {
      const headers = new Headers(options?.headers)
      const body = options?.body as string | undefined
      return { url, body: body === undefined ? undefined : (JSON.parse(body) as unknown), tag: headers.get('If-Match'), key: headers.get('Idempotency-Key') }
    })
}

const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }))

const theQuestion = () => screen.findByRole('dialog')

async function pick(field: string, option: string | RegExp) {
  await userEvent.click(within(await theQuestion()).getByRole('combobox', { name: field }))
  await userEvent.click(await screen.findByText(option, { selector: '.ant-select-item-option-content' }))
}

beforeEach(() => {
  first = {}
  answers = {
    'GET /auth/me': [200, AGENT],
    [`GET ${ORDER}`]: [200, DRAFT],
    [`GET ${API}/accounts/a-3`]: [200, { ...ACCOUNT, customerId: 'c-3', version: '1', currency: 'EUR' }],
    [`GET ${API}/sellable-offerings?channel=STAFF&segment=CONSUMER&limit=100`]: [
      200,
      {
        currency: 'EUR',
        items: [
          offer('v-35', 'LK-POST-35', 'POSTPAID', 'Field 35'),
          offer('v-x', 'LK-POST-X', 'POSTPAID', 'Extra line', ['LK-POST-35']),
          offer('v-pre', 'LK-PRE-10', 'PREPAID', 'Hop 10'),
          offer('v-bb', 'LK-BB-250', 'BROADBAND', 'Fibre 250'),
          offer('v-5g', 'LK-ADD-5G', 'ADDON', 'Extra 5 GiB'),
        ],
      },
    ],
    [`GET ${API}/numbers?state=AVAILABLE&limit=20`]: [200, { items: [{ id: 'n-1', number: '+9995550301', state: 'AVAILABLE' }] }],
    [`GET ${API}/numbers?pattern=07&state=AVAILABLE&limit=20`]: [200, { items: [{ id: 'n-7', number: '+9995550307', state: 'AVAILABLE' }] }],
    [`GET ${API}/sims?state=AVAILABLE&limit=20`]: [200, { items: [{ id: 's-1', iccid: '899990000000000021', state: 'AVAILABLE' }] }],
  }
  server.mockImplementation((url, options) => {
    const asked = `${options?.method ?? 'GET'} ${url as string}`
    const [status, content] = first[asked] ?? answers[asked] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    first[asked] = undefined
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

test('the list shows each order with its state and filters by it', async () => {
  const entry = { id: 'o-1', state: 'HELD', account: 'LK-100003', customer: 'Ilse Marten', currency: 'EUR', size: 3, createdAt: '2027-01-16T09:00:00Z' }
  answers[`GET ${API}/orders`] = [
    200,
    {
      items: [
        { ...entry, number: 'LK-O100012', monthly: '54.00' },
        { ...entry, id: 'o-2', state: 'DRAFT' },
      ],
    },
  ]
  answers[`GET ${API}/orders?state=HELD`] = [200, { items: [] }]
  const router = open('/console/orders')
  const link = await screen.findByRole('link', { name: 'LK-O100012' })
  expect(link.getAttribute('href')).toBe('/console/orders/o-1')
  expect(screen.getByText('Waits for credit')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Draft order' })).toBeTruthy()
  await router.navigate('/console/orders?state=HELD')
  expect(await screen.findByText('Nothing matches these filters')).toBeTruthy()
})

test('the first line makes the order and the price follows', async () => {
  const saved = { ...DRAFT, version: '2', items: [FIELD], price: undefined }
  answers[`POST ${API}/orders`] = [201, { ...DRAFT, version: '1', items: [], price: undefined }]
  answers[`PUT ${ORDER}/items`] = [200, saved]
  answers[`POST ${ORDER}/preview`] = [200, { ...DRAFT, items: [FIELD], price: { ...PRICE, rows: PRICE.rows.slice(0, 1) } }]
  answers[`GET ${ORDER}`] = [200, saved]
  const router = open('/console/orders/new?accountId=a-3')
  await press('Add a line')
  const dialog = within(await theQuestion())
  const save = () => dialog.getByRole<HTMLButtonElement>('button', { name: 'Add a line' })
  expect(save().disabled).toBe(true)
  await userEvent.click(dialog.getByRole('combobox', { name: 'Offer' }))
  await screen.findAllByText(/EUR/, { selector: '.ant-select-item-option-content' })
  expect(screen.getAllByText(/./, { selector: '.ant-select-item-option-content' }).map(({ textContent }) => textContent)).toEqual([
    expect.stringMatching(/^Field 35, EUR.35\.00 a month$/),
    expect.stringMatching(/^Extra line/),
    expect.stringMatching(/^Fibre 250/),
  ])
  await userEvent.click(screen.getByText(/^Field 35/, { selector: '.ant-select-item-option-content' }))
  await pick('Number', '+9995550301')
  expect(save().disabled).toBe(true)
  await pick('SIM card', '899990000000000021')
  await userEvent.click(save())
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/orders/o-1')
  })
  expect(await screen.findByText('Total with tax')).toBeTruthy()
  expect(sent()).toEqual([
    { url: `${API}/orders`, body: { accountId: 'a-3' }, tag: null, key: expect.any(String) as string },
    {
      url: `${ORDER}/items`,
      body: { items: [{ action: 'ADD', offeringVersionId: 'v-35', numberId: 'n-1', simId: 's-1' }] },
      tag: '"1"',
      key: null,
    },
    { url: `${ORDER}/preview`, body: undefined, tag: null, key: expect.any(String) as string },
  ])
})

test('a number is found by its last digits and an offer says what it needs', async () => {
  open('/console/orders/o-1')
  await press('Add a line')
  await pick('Offer', /^Extra line/)
  expect(await screen.findByText('It needs Field 35 on this account or in this order.')).toBeTruthy()
  await userEvent.type(within(await theQuestion()).getByRole('combobox', { name: 'Number' }), '07')
  await userEvent.click(await screen.findByText('+9995550307', { selector: '.ant-select-item-option-content' }))
  expect(await screen.findAllByText('+9995550307')).not.toHaveLength(0)
})

test('broadband asks for its access and for no number', async () => {
  answers[`PUT ${ORDER}/items`] = [200, DRAFT]
  open('/console/orders/o-1')
  await press('Add a line')
  await pick('Offer', /^Fibre 250/)
  const dialog = within(await theQuestion())
  await waitFor(() => {
    expect(dialog.queryByRole('combobox', { name: 'Number' })).toBeNull()
  })
  await userEvent.type(dialog.getByRole('textbox', { name: 'Access' }), ' LK-FTTH-77 ')
  await userEvent.click(dialog.getByRole('button', { name: 'Add a line' }))
  await waitFor(() => {
    expect(sent()[0]?.body).toEqual({ items: [wishOf(FIELD), wishOf(EXTRA), { action: 'ADD', offeringVersionId: 'v-bb', accessRef: 'LK-FTTH-77' }] })
  })
})

test('a draft shows what each item costs now and each month', async () => {
  open('/console/orders/o-1')
  const rows = within(await screen.findByRole('table', { name: 'Items' })).getAllByRole('row')
  const texts = rows.map((row) => row.textContent.replaceAll('\u00a0', ' '))
  expect(texts[1]).toMatch(/^1\. Field 35\+9995550301, SIM 899990000000000021Now is for .*16.* to .*31.*Change/)
  expect(texts[1]).toMatch(/EUR 21\.67EUR 42\.00$/)
  expect(texts[2]).toMatch(/Starts on (1 Feb|Feb 1)/)
  expect(texts[3]).toBe('Total with taxEUR 21.67EUR 54.00')
})

test('a business sees net prices and both totals', async () => {
  answers[`GET ${ORDER}`] = [200, { ...DRAFT, account: { ...ACCOUNT, segment: 'BUSINESS' } }]
  open('/console/orders/o-1')
  const rows = within(await screen.findByRole('table', { name: 'Items' })).getAllByRole('row')
  const texts = rows.map((row) => row.textContent.replaceAll('\u00a0', ' '))
  expect(texts[1]).toMatch(/EUR 18\.06EUR 35\.00$/)
  expect(texts.slice(3)).toEqual(['Total before taxEUR 18.06EUR 45.00', 'Total with taxEUR 21.67EUR 54.00'])
})

test('a removed item leaves the others as they were', async () => {
  answers[`PUT ${ORDER}/items`] = [200, { ...DRAFT, version: '4', items: [EXTRA] }]
  open('/console/orders/o-1')
  await press('Remove item 1')
  await waitFor(() => {
    expect(screen.queryByText('1. Field 35')).toBeNull()
  })
  expect(sent()[0]).toMatchObject({ body: { items: [{ action: 'ADD', offeringVersionId: 'v-x', numberId: 'n-2', simId: 's-2' }] }, tag: '"3"' })
  expect(document.activeElement?.getAttribute('aria-label')).toBe('Order')
})

test('faults stand beside their item and another number is one click away', async () => {
  answers[`POST ${ORDER}/submit`] = [
    422,
    {
      status: 422,
      detail: 'This order is not possible like this.',
      errors: [
        { pointer: '/items/1/numberId', detail: 'The hold on this number has ended.' },
        { pointer: '/accountId', detail: 'A person under 18 cannot get a line that is billed afterwards.' },
      ],
      numbers: [{ id: 'n-9', number: '+9995550309', state: 'AVAILABLE' }],
    },
  ]
  answers[`PUT ${ORDER}/items`] = [200, { ...DRAFT, version: '4' }]
  open('/console/orders/o-1')
  await press('Submit order')
  const alert = await screen.findByRole('alert')
  expect(alert.textContent).toContain('The order was not sent')
  expect(alert.textContent).toContain('A person under 18')
  expect(alert.textContent).not.toContain('The hold on this number')
  const [, first, second] = within(screen.getByRole('table', { name: 'Items' })).getAllByRole('row')
  expect(first?.textContent).not.toContain('The hold')
  expect(second?.textContent).toContain('The hold on this number has ended.')
  await press('Take +9995550309')
  await waitFor(() => {
    expect(screen.queryByRole('alert')).toBeNull()
  })
  expect(sent().at(-1)?.body).toEqual({ items: [wishOf(FIELD), { ...wishOf(EXTRA), numberId: 'n-9' }] })
})

test('a number that somebody else took leaves its item open and the rest is saved', async () => {
  const taken = { code: 'number.not-available', pointer: '/items/0/numberId', detail: 'This number is not free any more. Choose another one.' }
  first[`PUT ${ORDER}/items`] = [422, { status: 422, detail: 'Some items are not possible.', errors: [taken] }]
  answers[`PUT ${ORDER}/items`] = [200, { ...DRAFT, version: '4', items: [{ ...EXTRA, id: 'i-9', numberId: undefined, number: undefined }] }]
  open('/console/orders/o-1')
  await press('Remove item 1')
  expect((await screen.findByRole('alert')).textContent).toContain('Another order took what these items had')
  const [, only] = within(screen.getByRole('table', { name: 'Items' })).getAllByRole('row')
  expect(only?.textContent).toContain('1. Extra line')
  expect(only?.textContent).toContain('This number is not free any more.')
  expect(sent().map(({ body }) => body)).toEqual([{ items: [wishOf(EXTRA)] }, { items: [{ action: 'ADD', offeringVersionId: 'v-x', simId: 's-2' }] }])
})

test('a refusal beside a removed item stays with the item it means', async () => {
  answers[`PUT ${ORDER}/items`] = [
    422,
    { status: 422, detail: 'No.', errors: [{ code: 'offer.unknown', pointer: '/items/0/offeringVersionId', detail: 'There is no such offer.' }] },
  ]
  open('/console/orders/o-1')
  await press('Remove item 1')
  await screen.findByRole('alert')
  const [, one, two] = within(screen.getByRole('table', { name: 'Items' })).getAllByRole('row')
  expect(one?.textContent).not.toContain('There is no such offer.')
  expect(two?.textContent).toContain('There is no such offer.')
})

test('a changed item hands the focus to the order', async () => {
  answers[`PUT ${ORDER}/items`] = [
    200,
    {
      ...DRAFT,
      version: '4',
      items: [
        { ...FIELD, id: 'i-8' },
        { ...EXTRA, id: 'i-9' },
      ],
    },
  ]
  open('/console/orders/o-1')
  await press('Change item 1')
  await pick('Offer', /^Extra line/)
  await userEvent.click(within(await theQuestion()).getByRole('button', { name: 'Change' }))
  await waitFor(() => {
    expect(document.activeElement?.getAttribute('aria-label')).toBe('Order')
  })
})

test('a first line whose answer was lost can be sent again', async () => {
  const empty = { ...DRAFT, version: '1', items: [], price: undefined }
  answers[`POST ${API}/orders`] = [201, empty]
  answers[`GET ${ORDER}`] = [200, { ...empty, version: '2' }]
  first[`PUT ${ORDER}/items`] = [412, { status: 412, detail: 'Somebody changed this order.' }]
  answers[`PUT ${ORDER}/items`] = [200, { ...DRAFT, version: '3' }]
  const router = open('/console/orders/new?accountId=a-3')
  await press('Add a line')
  await pick('Offer', /^Field 35/)
  await pick('Number', '+9995550301')
  await pick('SIM card', '899990000000000021')
  await userEvent.click(within(await theQuestion()).getByRole('button', { name: 'Add a line' }))
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/orders/o-1')
  })
  expect(sent().map(({ tag }) => tag)).toEqual([null, '"1"', '"2"'])
})

test('after a refusal the dialog offers what is still free', async () => {
  const faults = [{ code: 'number.taken', pointer: '/items/2/numberId', detail: 'This number is not free any more. Choose another one.' }]
  answers[`PUT ${ORDER}/items`] = [422, { status: 422, detail: 'Some items are not possible.', errors: faults }]
  open('/console/orders/o-1')
  await press('Add a line')
  await pick('Offer', /^Field 35/)
  await pick('Number', '+9995550301')
  await pick('SIM card', '899990000000000021')
  answers[`GET ${API}/numbers?state=AVAILABLE&limit=20`] = [200, { items: [{ id: 'n-2', number: '+9995550302', state: 'AVAILABLE' }] }]
  await userEvent.click(within(await theQuestion()).getByRole('button', { name: 'Add a line' }))
  await within(await theQuestion()).findByText(/not free any more/)
  await pick('Number', '+9995550302')
  expect(within(await theQuestion()).getAllByText('+9995550302')).not.toEqual([])
})

test('nothing can be changed while the price is worked out', async () => {
  answers[`GET ${ORDER}`] = [200, { ...DRAFT, price: undefined }]
  const answer = server.getMockImplementation()
  let finish = () => undefined as unknown
  server.mockImplementation(async (url, options) => {
    if (url === `${ORDER}/preview`)
      await new Promise((resolve) => {
        finish = () => {
          resolve(undefined)
        }
      })
    return answer?.(url, options) ?? new Response()
  })
  answers[`POST ${ORDER}/preview`] = [200, { ...DRAFT, version: '4' }]
  open('/console/orders/o-1')
  expect(await screen.findByText('The price is being worked out.')).toBeTruthy()
  for (const name of ['Add a line', 'Change item 1', 'Remove item 1', 'Submit order'])
    expect(screen.getByRole<HTMLButtonElement>('button', { name }).disabled).toBe(true)
  finish()
  await waitFor(() => {
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Submit order' }).disabled).toBe(false)
  })
  expect(screen.queryByText('The price is being worked out.')).toBeNull()
})

test('an order that is in the way is one click away', async () => {
  answers[`POST ${ORDER}/submit`] = [409, { status: 409, detail: 'Another order is working on this line.', orderId: 'o-7' }]
  open('/console/orders/o-1')
  await press('Submit order')
  expect((await screen.findByRole('link', { name: 'Open that order' })).getAttribute('href')).toBe('/console/orders/o-7')
})

test('an item whose offer is not sold any more says so', async () => {
  answers[`GET ${ORDER}`] = [200, { ...DRAFT, items: [{ ...FIELD, offer: { ...FIELD.offer, offeringVersionId: 'v-old' } }] }]
  open('/console/orders/o-1')
  await press('Change item 1')
  expect(await screen.findByText('Its offer is not on sale any more. Choose another one.')).toBeTruthy()
})

test('a price that changed is shown again before the order can be sent', async () => {
  const newer = { ...PRICE, now: money('20.00', '24.00') }
  answers[`POST ${ORDER}/submit`] = [409, { status: 409, detail: 'The price changed.', shown: PRICE, current: newer }]
  answers[`POST ${ORDER}/preview`] = [200, { ...DRAFT, version: '4', price: newer }]
  open('/console/orders/o-1')
  await press('Submit order')
  expect((await screen.findByRole('alert')).textContent.replaceAll('\u00a0', ' ')).toContain('Before it was EUR 21.67 now and EUR 54.00 each month, with tax.')
  await waitFor(() => {
    expect(screen.getByText('Total with tax').closest('tr')?.textContent).toMatch(/24\.00/)
  })
  answers[`POST ${ORDER}/submit`] = [202, { ...SENT, version: '5' }]
  await press('Submit order')
  expect(await screen.findByText('The order was sent. Its number is LK-O100012.')).toBe(document.activeElement)
  expect(sent().at(-1)).toMatchObject({ url: `${ORDER}/submit`, tag: '"4"' })
})

test('a sent order shows its steps in columns and what they wait for', async () => {
  answers[`GET ${ORDER}`] = [200, SENT]
  open('/console/orders/o-1')
  const rows = within(await screen.findByRole('table', { name: 'Steps' })).getAllByRole('row')
  const cells = rows.map((row) => [...row.children].map(({ textContent }) => textContent))
  expect(cells).toEqual([
    ['Item', '1', '2', '3'],
    ['1. Field 35', 'Keep number and SIMNext', 'Create the lineWaits', ''],
    ['2. Extra line', 'Keep number and SIMNext', '', 'Create the lineWaitsAfter item 1'],
  ])
  expect(screen.queryByRole('button', { name: 'Submit order' })).toBeNull()
})

test('a held order says why, and only a supervisor releases it', async () => {
  answers[`GET ${ORDER}`] = [200, { ...SENT, state: 'HELD', holdReason: 'CREDIT' }]
  open('/console/orders/o-1')
  expect(await screen.findByText('An agent supervisor can release it.')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Release order' })).toBeNull()
  cleanup()
  answers['GET /auth/me'] = [200, { ...AGENT, permissions: [...AGENT.permissions, 'order.credit.release'] }]
  answers[`POST ${ORDER}/release`] = [200, SENT]
  open('/console/orders/o-1')
  await press('Release order')
  const dialog = within(await theQuestion())
  await userEvent.type(dialog.getByLabelText('Reason, kept with the change'), 'Pays today')
  await userEvent.click(dialog.getByRole('button', { name: 'Release order' }))
  expect(await screen.findByText('Accepted')).toBeTruthy()
  expect(screen.getByText('The order was released and goes on.')).toBe(document.activeElement)
  expect(sent().at(-1)).toMatchObject({ body: { reason: 'Pays today' }, tag: '"4"' })
})

test('who may only read sees a draft without its buttons', async () => {
  answers['GET /auth/me'] = [200, { ...AMIR, permissions: ['order.read'] }]
  answers[`GET ${ORDER}`] = [200, { ...DRAFT, price: undefined }]
  open('/console/orders/o-1')
  expect(await screen.findByText('1. Field 35')).toBeTruthy()
  expect(screen.queryByRole('button', { name: /line|Remove|Change|Submit/ })).toBeNull()
  expect(screen.queryByRole('link', { name: /Ilse Marten/ })).toBeNull()
  expect(sent()).toEqual([])
})

test('a new order without an account leads to the customers', async () => {
  open('/console/orders/new')
  expect(await screen.findByText('An order belongs to an account')).toBeTruthy()
})

test('a step stands one column after the last one it waits for', () => {
  const columns = columnsOf([
    { id: 'c', after: ['b', 'a'] },
    { id: 'b', after: ['a'] },
    { id: 'a', after: [] },
  ])
  expect([columns.get('a'), columns.get('b'), columns.get('c')]).toEqual([0, 1, 2])
})
