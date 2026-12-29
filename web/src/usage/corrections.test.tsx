import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from '../App'
import type { ReratingJob, UsageCharge } from '../generated/charging'
import type { Account, Customer, Offering, OfferingHistory } from '../generated/commerce'
import { NADIA } from '../session/testing'

const API = '/api/charging/v1'
const JOBS = `${API}/rerating-jobs`
const MIB = 1_048_576
const TOMAS = {
  ...NADIA,
  id: 'tomas',
  username: 'tomas.billing',
  roles: ['billing-operator'],
  permissions: ['customer.read', 'catalog.read', 'usage.read', 'usage.unfunded.read', 'usage.correct'],
}
const GRETA = { ...TOMAS, id: 'greta', username: 'greta.finance', roles: ['finance-controller'], permissions: ['usage.read', 'usage.unfunded.read', 'usage.correct.approve'] }

const ACCOUNT: Account = {
  id: 'a-1',
  version: '1',
  customerId: 'c-1',
  number: 'LK-100004',
  kind: 'PREPAID',
  currency: 'EUR',
  zone: 'Europe/Berlin',
  cycleDay: 1,
  paymentTermsDays: 14,
  segment: 'CONSUMER',
  risk: 'LOW',
  state: 'OPEN',
  openedAt: '2027-01-01T09:00:00Z',
}

const CUSTOMER = { id: 'c-1', version: '1', name: 'Mira Thorne', state: 'ACTIVE', kind: 'PERSON', accounts: [ACCOUNT], contacts: [] } as unknown as Customer

const LATE: UsageCharge = {
  id: 'u-1',
  accountId: 'a-1',
  line: '+9995550101',
  source: 'RECORD',
  ratingGroup: 10,
  unit: 'BYTE',
  from: '2027-01-31T21:50:00Z',
  at: '2027-01-31T22:50:00Z',
  units: String(3 * MIB),
  allowanceUnits: String(MIB),
  net: '0.021000',
  tax: '0.004200',
  gross: '0.025200',
  currency: 'EUR',
  periodStart: '2027-01-01',
  late: true,
  ratingVersion: 1,
  explanation: {
    offer: 'Mobile M',
    price: '0.001000',
    taxRate: '0.2',
    onlineUnits: MIB,
    recordUnits: 3 * MIB,
    parts: [
      { kind: 'ALLOWANCE', bucketId: 'b-1', units: String(MIB), before: String(MIB), after: '0' },
      { kind: 'WALLET', bucketId: 'b-2', units: String(2 * MIB), steps: 21, amount: '0.025200' },
      { kind: 'UNFUNDED', units: String(MIB), amount: '0.010000' },
    ],
  },
}

const BACK: UsageCharge = { ...LATE, id: 'u-2', source: 'REVERSAL', late: false, reverses: 'u-0', net: '-0.021000', explanation: { ...LATE.explanation, reason: 'Charged wrong' } }

const COMPARED: ReratingJob = {
  id: 'j-1',
  accountIds: ['a-1'],
  newOfferingVersionId: 'v-2',
  newOffer: 'Mobile M',
  from: '2026-12-31T23:00:00Z',
  to: '2027-01-05T23:00:00Z',
  reason: 'The price was wrong',
  dryRun: false,
  state: 'COMPARED',
  requestedBy: 'tomas.billing',
  requestedAt: '2027-01-06T09:00:00Z',
  currency: 'EUR',
  charges: 2,
  oldSum: '0.002000',
  newSum: '0.004000',
  unfundedUnits: '0',
  doneCharges: 0,
  doneOldSum: '0',
  doneNewSum: '0',
}

const server = vi.fn<typeof fetch>()
let answers: Record<string, [status: number, content: unknown]>

function open(address: string) {
  render(<App router={createMemoryRouter(routes, { initialEntries: [address] })} />)
}

function sent(method: string, url: string) {
  return server.mock.calls.filter(([address, options]) => address === url && options?.method === method).map(([, options]) => JSON.parse((options?.body as string | undefined) ?? 'null') as unknown)
}

const lastDialog = async () => (await screen.findAllByRole('dialog')).at(-1) as HTMLElement

beforeEach(() => {
  answers = {
    'GET /auth/me': [200, TOMAS],
    'GET /api/commerce/v1/customers/c-1': [200, CUSTOMER],
    'GET /api/commerce/v1/accounts/a-1': [200, ACCOUNT],
    [`GET ${API}/usage?accountId=a-1`]: [200, { items: [LATE, BACK] }],
    [`GET ${JOBS}`]: [200, { items: [COMPARED] }],
    'GET /api/commerce/v1/offerings?limit=100': [
      200,
      { items: [{ id: 'o-1', code: 'LK-M', kind: 'POSTPAID', name: 'Mobile M', currency: 'EUR', state: 'PUBLISHED', draftWaiting: false } satisfies Offering] },
    ],
    'GET /api/commerce/v1/offerings/o-1': [
      200,
      { id: 'o-1', code: 'LK-M', kind: 'POSTPAID', currency: 'EUR', versions: [{ id: 'v-2', number: 2, state: 'PUBLISHED', name: 'Mobile M' }] } as unknown as OfferingHistory,
    ],
  }
  server.mockImplementation((url, options) => {
    const [status, content] = answers[`${options?.method ?? 'GET'} ${String(url)}`] ?? [404, { detail: `Nothing at ${String(url)}` }]
    return Promise.resolve(Response.json(content, { status }))
  })
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  server.mockReset()
  vi.unstubAllGlobals()
})

test('the usage of an account tells what is late and what was taken back', async () => {
  open('/console/customers/c-1?tab=usage')

  const table = await screen.findByRole('table', { name: 'Usage' })
  const [, late, back] = within(table).getAllByRole('row')
  expect(late?.textContent).toContain('Home data')
  expect(late?.textContent).toContain('3 MiB')
  expect(late?.textContent).toContain('Late, for an earlier period')
  expect(back?.textContent).toContain('Takes a charge back')
})

test('usage of a closed period that was rated again says both', async () => {
  answers[`GET ${API}/usage?accountId=a-1`] = [200, { items: [{ ...LATE, ratingVersion: 2 }] }]
  open('/console/customers/c-1?tab=usage')

  expect((await screen.findByRole('row', { name: /Home data/ })).textContent).toContain('Rated again, late')
})

test('a charge explains itself', async () => {
  open('/console/customers/c-1?tab=usage&open=u-1')

  const drawer = await screen.findByRole('dialog', { name: /Why home data costs/ })
  expect(drawer.textContent).toContain('1 MiB from the allowance. It had 1 MiB left, then 0')
  expect(drawer.textContent).toMatch(/2 MiB from the wallet: EUR\s0.0252 with tax/)
  expect(drawer.textContent).toContain('1 MiB not charged')
  expect(drawer.textContent).toContain('1 MiB counted live, 3 MiB in files')
  expect(drawer.textContent).toContain('so it goes on the next bill')
  expect(drawer.textContent).toContain('20 %')
})

test('a charge on the bill gets its tax on the invoice', async () => {
  answers[`GET ${API}/usage?accountId=a-1`] = [200, { items: [{ ...LATE, tax: '0', gross: '0.021000' }] }]
  open('/console/customers/c-1?tab=usage&open=u-1')

  const drawer = await screen.findByRole('dialog', { name: /Why home data costs/ })
  expect(drawer.textContent).toContain('TaxAdded on the invoice (20 %)')
  expect(drawer.textContent).not.toContain('With tax')
})

test('a billing operator takes a charge back with a reason', async () => {
  const user = userEvent.setup()
  answers[`POST ${API}/charges/u-1/reverse`] = [201, { ...BACK, reverses: 'u-1' }]
  open('/console/customers/c-1?tab=usage&open=u-1')

  await user.click(await screen.findByRole('button', { name: 'Take back' }))
  const dialog = await lastDialog()
  expect(within(dialog).getByRole<HTMLButtonElement>('button', { name: 'Take back' }).disabled).toBe(true)
  await user.type(within(dialog).getByLabelText(/Reason/), 'Charged wrong')
  await user.click(within(dialog).getByRole('button', { name: 'Take back' }))

  await vi.waitFor(() => {
    expect(sent('POST', `${API}/charges/u-1/reverse`)).toEqual([{ reason: 'Charged wrong' }])
  })
})

test('nobody takes a reversal back, and an agent takes nothing back', async () => {
  open('/console/customers/c-1?tab=usage&open=u-2')
  expect(await screen.findByText('Charged wrong')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Take back' })).toBeNull()
  cleanup()

  answers['GET /auth/me'] = [200, { ...NADIA, permissions: ['customer.read', 'usage.read'] }]
  open('/console/customers/c-1?tab=usage&open=u-1')
  expect(await screen.findByText('Mobile M')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Take back' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'Rate again' })).toBeNull()
})

test('a job shows the difference and finance approves it', async () => {
  const user = userEvent.setup()
  answers['GET /auth/me'] = [200, GRETA]
  answers[`POST ${JOBS}/j-1/approve`] = [200, { ...COMPARED, state: 'APPROVED', approvedBy: 'greta.finance', approvedAt: '2027-01-06T10:00:00Z' }]
  open('/console/charging/rerating?open=j-1')

  const drawer = await screen.findByRole('dialog', { name: 'Rate again: 1 account' })
  expect(drawer.textContent).toMatch(/Sum nowEUR\s0.002/)
  expect(drawer.textContent).toMatch(/Sum at the new priceEUR\s0.004/)
  expect(drawer.textContent).toMatch(/Difference\+EUR\s0.002/)
  await user.click(within(drawer).getByRole('button', { name: 'Approve' }))
  await user.click(within(await lastDialog()).getByRole('button', { name: 'Approve' }))

  expect(await screen.findByText('The job was approved and starts now.')).toBeTruthy()
  expect(sent('POST', `${JOBS}/j-1/approve`)).toHaveLength(1)
})

test('the person who planned a job, and a comparison alone, cannot be approved', async () => {
  answers['GET /auth/me'] = [200, { ...TOMAS, permissions: [...TOMAS.permissions, 'usage.correct.approve'] }]
  open('/console/charging/rerating?open=j-1')
  expect(await screen.findByText(/You planned this yourself/)).toBeTruthy()
  cleanup()

  answers['GET /auth/me'] = [200, GRETA]
  answers[`GET ${JOBS}`] = [200, { items: [{ ...COMPARED, dryRun: true }] }]
  open('/console/charging/rerating?open=j-1')
  expect(await screen.findByText(/This was only a comparison/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull()
})

test('a failed job tells why', async () => {
  answers[`GET ${JOBS}`] = [200, { items: [{ ...COMPARED, charges: undefined, oldSum: undefined, newSum: undefined, state: 'FAILED', failure: 'PRICE_MISSING' }] }]
  open('/console/charging/rerating?open=j-1')

  expect(await screen.findByText(/The new offer has no price/)).toBeTruthy()
})

test('a job is planned for one account', async () => {
  const user = userEvent.setup()
  answers[`POST ${JOBS}`] = [202, { ...COMPARED, state: 'PLANNED' }]
  open('/console/charging/rerating/new?account=a-1')

  expect(await screen.findByText(/All usage of account LK-100004/)).toBeTruthy()
  expect(screen.queryByLabelText('Charged by the offer')).toBeNull()
  await user.click(screen.getByRole('button', { name: 'Compare' }))
  expect(await screen.findByText('Give a reason.')).toBeTruthy()
  expect(sent('POST', JOBS)).toEqual([])

  await user.click(screen.getByLabelText('Take the price from the offer'))
  await user.click(await screen.findByTitle('LK-M, Mobile M'))
  await user.click(screen.getByLabelText('Its version'))
  await user.click(await screen.findByTitle('Mobile M, version 2'))
  await user.type(screen.getByLabelText('First day of use'), '2027-01-01')
  await user.type(screen.getByLabelText('Last day of use'), '2027-01-05')
  await user.type(screen.getByLabelText('Reason'), 'The price was wrong')
  await user.click(screen.getByRole('button', { name: 'Compare' }))

  expect(await screen.findByRole('dialog', { name: 'Rate again: 1 account' })).toBeTruthy()
  expect(sent('POST', JOBS)).toEqual([
    { accountIds: ['a-1'], newOfferingVersionId: 'v-2', from: '2027-01-01', to: '2027-01-05', reason: 'The price was wrong', dryRun: false },
  ])
})
