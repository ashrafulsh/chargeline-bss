import { expect, type Page } from '@playwright/test'
import { randomInt, randomUUID } from 'node:crypto'

const anyOf = <Row>(rows: Row[]) => (rows.length > 0 ? rows[randomInt(rows.length)] : undefined)

const COMMERCE = '/api/commerce/v1'

export interface Listed<Row> {
  items: Row[]
}

export async function read<Answer>(page: Page, path: string) {
  const answer = await page.request.get(`${COMMERCE}${path}`)
  expect(answer.ok()).toBe(true)
  return (await answer.json()) as Answer
}

interface Wish {
  data?: object
  version?: string
}

export async function call<Answer>(page: Page, method: 'POST' | 'PUT', path: string, { data, version }: Wish = {}) {
  const token = (await page.context().cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const answer = await page.request.fetch(path, {
    method,
    headers: {
      'X-XSRF-TOKEN': token,
      ...(method === 'POST' ? { 'Idempotency-Key': randomUUID() } : {}),
      ...(version === undefined ? {} : { 'If-Match': `"${version}"` }),
    },
    ...(data ? { data } : {}),
  })
  expect(answer.ok(), await answer.text()).toBe(true)
  return (await answer.json()) as Answer
}

export const send = <Answer>(page: Page, method: 'POST' | 'PUT', path: string, wish: Wish = {}) => call<Answer>(page, method, `${COMMERCE}${path}`, wish)

export function make<Answer>(page: Page, path: string, data: object) {
  return send<Answer>(page, 'POST', path, { data })
}

export async function newCustomer(page: Page, name: string, kind: 'POSTPAID' | 'PREPAID' = 'POSTPAID', contacts: { kind: 'EMAIL' | 'PHONE'; value: string }[] = []) {
  return make<{ id: string; accounts: { id: string; number: string }[] }>(page, '/customers', {
    kind: 'INDIVIDUAL',
    name,
    segment: 'CONSUMER',
    birthDate: '1990-04-12',
    contacts,
    account: { kind, cycleDay: 1 },
  })
}

interface Order {
  id: string
  version: string
  number: string
  state: string
  items: { subscriptionId?: string }[]
}

export async function orderLine(page: Page, account: string | undefined, offer: string, numberId: string | undefined) {
  const offers = await read<Listed<{ code: string; versionId: string }>>(page, '/sellable-offerings?channel=STAFF&segment=CONSUMER&limit=100')
  const cards = await read<Listed<{ id: string }>>(page, '/sims?state=AVAILABLE&limit=100')
  const draft = await make<Order>(page, '/orders', { accountId: account })
  const wish = {
    action: 'ADD',
    offeringVersionId: offers.items.find(({ code }) => code === offer)?.versionId,
    numberId,
    simId: anyOf(cards.items)?.id,
  }
  const filled = await send<Order>(page, 'PUT', `/orders/${draft.id}/items`, { data: { items: [wish] }, version: draft.version })
  const priced = await send<Order>(page, 'POST', `/orders/${draft.id}/preview`, { version: filled.version })
  return send<Order>(page, 'POST', `/orders/${draft.id}/submit`, { version: priced.version })
}

export async function numberEndingOn(page: Page, wanted: (number: string) => boolean, digits = '') {
  const free = await read<Listed<{ id: string; number: string }>>(page, `/numbers?state=AVAILABLE&limit=100${digits ? `&pattern=${digits}` : ''}`)
  const found = anyOf(free.items.filter(({ number }) => wanted(number)))
  if (!found) throw new Error('no free number ends like this')
  return found
}

export const works = (number: string) => !/9[789]$/.test(number)
