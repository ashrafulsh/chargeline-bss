import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { OfferingTerms, OfferingVersion } from '../generated/commerce'
import { LENA, NADIA } from '../session/testing'

const OFFERINGS = '/api/commerce/v1/offerings'
const VERSIONS = '/api/commerce/v1/offering-versions'
const FIELD = {
  id: 'o-20',
  code: 'LK-POST-20',
  kind: 'POSTPAID',
  name: 'Field 20',
  currency: 'EUR',
  monthlyPrice: '20.00',
  state: 'PUBLISHED',
  sale: 'ON_SALE',
  draftWaiting: true,
}
const POCKET = { id: 'o-10', code: 'LK-PRE-10', kind: 'PREPAID', name: 'Pocket 10', currency: 'EUR', state: 'DRAFT', draftWaiting: false }

const TERMS: OfferingTerms = {
  name: 'Field 20',
  description: 'For everyday use',
  speedProfile: 'MB-50',
  channels: ['STAFF', 'PARTNER'],
  segments: ['CONSUMER'],
  requiresCodes: [],
  monthlyPrice: { amount: '20.00', taxCategory: 'DEMO-STD' },
  usagePrices: [
    { ratingGroup: 10, amount: '0.001', stepUnits: 102_400, minimumUnits: 0, taxCategory: 'DEMO-STD' },
    { ratingGroup: 30, amount: '0.045', stepUnits: 30, minimumUnits: 60, taxCategory: 'DEMO-STD' },
  ],
  allowances: [{ ratingGroups: [10], amount: 5_368_709_120, shareable: false, stopWhenEmpty: false }],
}

const SOLD: OfferingVersion = {
  id: 'v-1',
  offeringId: 'o-20',
  code: 'LK-POST-20',
  kind: 'POSTPAID',
  number: 1,
  state: 'PUBLISHED',
  sale: 'ON_SALE',
  version: '3',
  currency: 'EUR',
  terms: { ...TERMS, sellableFrom: '2026-06-30T22:00:00Z' },
  monthlyPrice: { net: '20.00', gross: '24.00' },
  publishedAt: '2026-06-30T22:00:00Z',
  publishedBy: 'lena.catalog',
  subscribers: 0,
  faults: [],
}

const DRAFT: OfferingVersion = {
  ...SOLD,
  id: 'v-2',
  number: 2,
  state: 'DRAFT',
  sale: undefined,
  version: '1',
  terms: { ...TERMS, monthlyPrice: { amount: '21.00', taxCategory: 'DEMO-STD' } },
  monthlyPrice: { net: '21.00', gross: '25.20' },
  publishedAt: undefined,
  publishedBy: undefined,
}

const FIRST = { id: 'v-1', number: 1, state: 'PUBLISHED', sale: 'ON_SALE', name: 'Field 20', sellableFrom: '2026-06-30T22:00:00Z' }
const SECOND = { id: 'v-2', number: 2, state: 'DRAFT', name: 'Field 20' }

type Answer = [status: number, content: unknown]

const server = vi.fn<typeof fetch>()
let answers: Record<string, Answer>

function history(...versions: object[]): Answer {
  return [200, { id: 'o-20', code: 'LK-POST-20', kind: 'POSTPAID', versions }]
}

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

function withoutMotion() {
  const ask = globalThis.matchMedia
  vi.stubGlobal('matchMedia', (media: string) => ({ ...ask(media), matches: true }))
}

async function theQuestion(title: string) {
  return within((await screen.findByText(title)).closest<HTMLElement>('[role=dialog]') as HTMLElement)
}

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, LENA],
    [`GET ${OFFERINGS}`]: [200, { items: [FIELD, POCKET] }],
    [`GET ${OFFERINGS}?state=PUBLISHED&limit=100`]: [200, { items: [FIELD] }],
    [`GET ${OFFERINGS}/o-20`]: history(SECOND, FIRST),
    [`GET ${VERSIONS}/v-1`]: [200, SOLD],
    [`GET ${VERSIONS}/v-2`]: [200, DRAFT],
    'GET /api/commerce/v1/tax-categories': [
      200,
      [
        { code: 'DEMO-STD', displayRate: '0.20' },
        { code: 'DEMO-STATE', displayRate: '0.07' },
      ],
    ],
  }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${url as string}`] ?? [404, { status: 404, detail: `nothing at ${url as string}` }]
    const body = status === 204 ? null : JSON.stringify(content)
    return Promise.resolve(new Response(body, { status, headers: body === null ? {} : { 'content-type': 'application/json' } }))
  })
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  server.mockReset()
})

test('the list says what is on sale and where a draft waits, and leads to the offer', async () => {
  open('/console/catalog')
  const field = await screen.findByRole('row', { name: /LK-POST-20/ })
  expect(field.textContent).toMatch(/Field 20.*Postpaid.*EUR.20\.00.*On sale.*Draft waiting/)
  expect(screen.getByRole('row', { name: /LK-PRE-10/ }).textContent).toMatch(/Prepaid.*–.*Draft/)
  await userEvent.click(within(field).getByRole('link', { name: 'LK-POST-20' }))
  expect(await screen.findByRole('heading', { level: 1, name: 'Field 20' })).toBeTruthy()
})

test('the state filter asks the server', async () => {
  answers[`GET ${OFFERINGS}?state=DRAFT`] = [200, { items: [POCKET] }]
  open('/console/catalog?state=DRAFT')
  expect(await screen.findByRole('row', { name: /LK-PRE-10/ })).toBeTruthy()
  expect(screen.queryByRole('row', { name: /LK-POST-20/ })).toBeNull()
})

test('a person who only reads gets words and no button', async () => {
  answers['GET /auth/me'] = [200, { ...NADIA, permissions: ['catalog.read'] }]
  open('/console/catalog/o-20')
  const prices = within(await screen.findByRole('region', { name: 'Prices' }))
  expect(prices.getByText(/EUR.21\.00 net, EUR.25\.20 with tax/)).toBeTruthy()
  expect(prices.getByText(/EUR.0\.001 for each started 100 KiB/)).toBeTruthy()
  expect(prices.getByText(/EUR.0\.045 for each started 30 s, at least 1 min/)).toBeTruthy()
  expect(screen.getByText('5 GiB')).toBeTruthy()
  for (const name of [/save/i, /publish/i, /delete/i, /change/i, /stop/i]) expect(screen.queryByRole('button', { name })).toBeNull()
  expect(screen.queryByRole('textbox')).toBeNull()
})

test('a new offer is made once and opened', async () => {
  answers[`POST ${OFFERINGS}`] = [201, { ...DRAFT, number: 1 }]
  const router = open('/console/catalog')
  await userEvent.click(await screen.findByRole('link', { name: 'New offer' }))
  await userEvent.type(await screen.findByLabelText('Code'), 'lk-post-20')
  await userEvent.type(screen.getByLabelText('Name'), 'Field 20')
  await userEvent.click(screen.getByRole('radio', { name: /^Postpaid/ }))
  await userEvent.click(screen.getByRole('button', { name: 'Create draft' }))
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/catalog/o-20')
  })
  const [create] = sent('POST')
  expect(create).toMatchObject({ url: OFFERINGS, body: { code: 'LK-POST-20', name: 'Field 20', kind: 'POSTPAID' } })
  expect(create?.key).toMatch(/^[0-9a-f-]{36}$/)
})

test('a draft is saved with all its terms and its version', async () => {
  answers[`PUT ${VERSIONS}/v-2`] = [200, { ...DRAFT, version: '2' }]
  open('/console/catalog/o-20')
  const name = await screen.findByLabelText<HTMLInputElement>('Name')
  await userEvent.clear(name)
  await userEvent.type(name, 'Field 21')
  await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
  expect(await screen.findByText('Draft saved.')).toBeTruthy()
  expect(sent('PUT')).toEqual([{ url: `${VERSIONS}/v-2`, tag: '"1"', key: null, body: { ...DRAFT.terms, name: 'Field 21' } }])
})

test('the start is typed in the time of the operator, and an empty monthly price is no price', async () => {
  answers[`PUT ${VERSIONS}/v-2`] = [200, DRAFT]
  open('/console/catalog/o-20')
  await userEvent.type(await screen.findByLabelText('Sold from'), '2027-02-01T00:00')
  await userEvent.clear(within(screen.getByRole('region', { name: 'Prices' })).getByLabelText('A month'))
  await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
  await screen.findByText('Draft saved.')
  expect(sent('PUT')[0]?.body).toMatchObject({ sellableFrom: '2027-01-31T23:00:00.000Z' })
  expect(sent('PUT')[0]?.body).not.toHaveProperty('monthlyPrice')
})

test('a refused price is shown at its field', async () => {
  answers[`PUT ${VERSIONS}/v-2`] = [
    422,
    {
      status: 422,
      detail: 'Some values are not possible.',
      errors: [{ code: 'price.negative', pointer: '/usagePrices/1/amount', detail: 'A price is zero or more.' }],
    },
  ]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }))
  expect(await within(screen.getByRole('group', { name: 'Usage price 2' })).findByText('A price is zero or more.')).toBeTruthy()
})

test('an amount that is no whole number is not sent', async () => {
  open('/console/catalog/o-20')
  const amount = within(await screen.findByRole('group', { name: 'Allowance 1' })).getByLabelText('Amount')
  await userEvent.clear(amount)
  await userEvent.type(amount, 'lots')
  await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
  expect(await screen.findByText('Write a whole number of units.')).toBeTruthy()
  expect(sent('PUT')).toEqual([])
})

test('a draft with faults cannot be published, and each fault leads to its field', async () => {
  withoutMotion()
  answers[`GET ${VERSIONS}/v-2`] = [
    200,
    {
      ...DRAFT,
      faults: [
        { code: 'price.digits', pointer: '/monthlyPrice/amount', detail: 'This currency has 2 digits after the point.' },
        { code: 'allowance.unpriced', pointer: '/allowances/0', detail: 'Give this usage a price for afterwards.' },
      ],
    },
  ]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }))
  const question = await theQuestion('Publish: Field 20, version 2')
  expect(question.getByRole<HTMLButtonElement>('button', { name: 'Publish' }).disabled).toBe(true)
  expect(question.getByRole('button', { name: /Allowance 1/ })).toBeTruthy()
  await userEvent.click(question.getByRole('button', { name: /A month.*This currency has 2 digits/ }))
  await waitFor(() => {
    expect(document.activeElement).toBe(screen.getByLabelText('A month'))
  })
  expect(sent('POST')).toEqual([])
})

test('a draft is published after a look at what it replaces', async () => {
  answers[`POST ${VERSIONS}/v-2/publish`] = [200, { ...DRAFT, state: 'PUBLISHED', sale: 'ON_SALE', version: '2' }]
  answers[`GET ${VERSIONS}/v-1`] = [200, { ...SOLD, subscribers: 12 }]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }))
  const question = await theQuestion('Publish: Field 20, version 2')
  expect(question.getByText(/Every check passed/)).toBeTruthy()
  expect(await question.findByText(/12 lines stay on version 1/)).toBeTruthy()
  answers[`GET ${OFFERINGS}/o-20`] = history({ ...SECOND, state: 'PUBLISHED', sale: 'ON_SALE' }, { ...FIRST, sale: 'ENDED' })
  answers[`GET ${VERSIONS}/v-2`] = answers[`POST ${VERSIONS}/v-2/publish`] as Answer
  await userEvent.click(question.getByRole('button', { name: 'Publish' }))
  expect(await screen.findByRole('button', { name: 'Stop selling' })).toBeTruthy()
  expect(sent('POST')).toEqual([{ url: `${VERSIONS}/v-2/publish`, body: undefined, tag: '"1"', key: null }])
  expect(screen.queryByRole('button', { name: 'Save draft' })).toBeNull()
})

test('what is not saved cannot be published', async () => {
  open('/console/catalog/o-20')
  await userEvent.type(await screen.findByLabelText('Name'), ' plus')
  expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Publish' }).disabled).toBe(true)
  expect(screen.getByText('Save before you publish.')).toBeTruthy()
})

test('a published offer is changed with a new draft', async () => {
  answers[`GET ${OFFERINGS}/o-20`] = history(FIRST)
  answers[`POST ${OFFERINGS}/o-20/versions`] = [201, DRAFT]
  open('/console/catalog/o-20')
  const change = await screen.findByRole('button', { name: 'Change this offer' })
  answers[`GET ${OFFERINGS}/o-20`] = history(SECOND, FIRST)
  await userEvent.click(change)
  expect(await screen.findByRole('button', { name: 'Save draft' })).toBeTruthy()
  expect(sent('POST')[0]?.key).toMatch(/^[0-9a-f-]{36}$/)
})

test('two versions are compared by what differs', async () => {
  open('/console/catalog/o-20?with=v-1')
  const table = await screen.findByRole('table')
  expect(within(table).getAllByRole('row')).toHaveLength(3)
  expect(table.textContent).toMatch(/A month.*EUR.20\.00.*EUR.21\.00/)
  await userEvent.click(screen.getByRole('button', { name: 'Back to version 2' }))
  expect(await screen.findByRole('button', { name: 'Save draft' })).toBeTruthy()
})

test('deleting the only draft leads back to the list', async () => {
  answers[`GET ${OFFERINGS}/o-20`] = history(SECOND)
  answers[`DELETE ${VERSIONS}/v-2`] = [204, undefined]
  const router = open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Delete draft' }))
  await userEvent.click((await theQuestion('Delete draft: Field 20, version 2')).getByRole('button', { name: 'Delete draft' }))
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/catalog')
  })
  expect(sent('DELETE')[0]?.tag).toBe('"1"')
})

test('an offer that does not exist says so', async () => {
  open('/console/catalog/o-99')
  expect(await screen.findByText('This offer could not be loaded')).toBeTruthy()
})

test('a start in the past leads to its field', async () => {
  withoutMotion()
  answers[`GET ${VERSIONS}/v-2`] = [200, { ...DRAFT, faults: [{ code: 'sellable-from.past', pointer: '/sellableFrom', detail: 'The start is in the past.' }] }]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }))
  await userEvent.click((await theQuestion('Publish: Field 20, version 2')).getByRole('button', { name: /^Sold from/ }))
  await waitFor(() => {
    expect(document.activeElement).toBe(screen.getByLabelText('Sold from'))
  })
})

test('a comparison does not cost what was typed', async () => {
  open('/console/catalog/o-20')
  await userEvent.type(await screen.findByLabelText('Name'), ' plus')
  await userEvent.click(screen.getByRole('combobox', { name: 'Compare with' }))
  await userEvent.click(await screen.findByTitle('Version 1'))
  expect(await screen.findByRole('table')).toBeTruthy()
  expect(screen.queryByRole('textbox', { name: 'Name' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Back to version 2' }))
  expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'Name' }).value).toBe('Field 20 plus')
})

test('nobody leaves a draft with unsaved text without being asked', async () => {
  const router = open('/console/catalog/o-20')
  await userEvent.type(await screen.findByLabelText('Name'), ' plus')
  await userEvent.click(screen.getByRole('link', { name: 'Version 1' }))
  await userEvent.click((await theQuestion('Leave without saving?')).getByRole('button', { name: 'Stay here' }))
  expect(router.state.location.search).toBe('')
  expect(screen.getByLabelText<HTMLInputElement>('Name').value).toBe('Field 20 plus')
  await userEvent.click(screen.getByRole('link', { name: 'Catalog' }))
  await userEvent.click((await theQuestion('Leave without saving?')).getByRole('button', { name: 'Leave' }))
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/catalog')
  })
})

test('a draft with unsaved text is deleted without a second question', async () => {
  answers[`GET ${OFFERINGS}/o-20`] = history(SECOND)
  answers[`DELETE ${VERSIONS}/v-2`] = [204, undefined]
  const router = open('/console/catalog/o-20')
  await userEvent.type(await screen.findByLabelText('Name'), ' plus')
  await userEvent.click(screen.getByRole('button', { name: 'Delete draft' }))
  await userEvent.click((await theQuestion('Delete draft: Field 20, version 2')).getByRole('button', { name: 'Delete draft' }))
  await waitFor(() => {
    expect(router.state.location.pathname).toBe('/console/catalog')
  })
})

test('the question before publishing names no version whose sale has ended', async () => {
  answers[`GET ${OFFERINGS}/o-20`] = history(
    { ...SECOND, number: 3 },
    { ...FIRST, id: 'v-0', number: 2, state: 'RETIRED', sale: undefined },
    { ...FIRST, sale: 'ENDED' },
  )
  answers[`GET ${VERSIONS}/v-2`] = [200, { ...DRAFT, number: 3 }]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }))
  const question = await theQuestion('Publish: Field 20, version 3')
  expect(question.getByText(/Every check passed/)).toBeTruthy()
  expect(question.queryByText(/Version 1/)).toBeNull()
})

test('the question before publishing says when nothing is sold in between', async () => {
  answers[`GET ${VERSIONS}/v-1`] = [200, { ...SOLD, sellableTo: '2027-01-31T23:00:00Z' }]
  answers[`GET ${VERSIONS}/v-2`] = [200, { ...DRAFT, terms: { ...DRAFT.terms, sellableFrom: '2027-02-28T23:00:00Z' } }]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }))
  const question = await theQuestion('Publish: Field 20, version 2')
  expect(await question.findByText(/Version 1 is sold until Feb 1, 2027.*nobody can order the offer until this version starts/)).toBeTruthy()
})

test('stopping a planned version says that the one before still ends', async () => {
  answers[`GET ${OFFERINGS}/o-20`] = history({ ...FIRST, id: 'v-2', number: 2, sale: 'PLANNED', sellableFrom: '2027-01-31T23:00:00Z' }, FIRST)
  answers[`GET ${VERSIONS}/v-2`] = [200, { ...SOLD, id: 'v-2', number: 2, sale: 'PLANNED', terms: { ...TERMS, sellableFrom: '2027-01-31T23:00:00Z' } }]
  open('/console/catalog/o-20')
  await userEvent.click(await screen.findByRole('button', { name: 'Stop selling' }))
  const question = await theQuestion('Stop selling: Field 20, version 2')
  expect(question.getByText(/The version before it still ends on Feb 1, 2027/)).toBeTruthy()
})

test('a price with another tax category is not shown with the old tax', async () => {
  open('/console/catalog/o-20')
  const prices = within(await screen.findByRole('region', { name: 'Prices' }))
  expect(await prices.findByText(/EUR.25\.20 with tax/)).toBeTruthy()
  await userEvent.click(prices.getAllByRole('combobox', { name: 'Tax category' })[0] as HTMLElement)
  await userEvent.click(await screen.findByTitle('DEMO-STATE, 7%'))
  expect(prices.queryByText(/EUR.25\.20 with tax/)).toBeNull()
})
