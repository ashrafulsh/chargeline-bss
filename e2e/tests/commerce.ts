import { expect, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

const COMMERCE = '/api/commerce/v1'

export interface Listed<Row> {
  items: Row[]
}

export async function read<Answer>(page: Page, path: string) {
  const answer = await page.request.get(`${COMMERCE}${path}`)
  expect(answer.ok()).toBe(true)
  return (await answer.json()) as Answer
}

export async function make<Answer>(page: Page, path: string, data: object) {
  const token = (await page.context().cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const answer = await page.request.post(`${COMMERCE}${path}`, { headers: { 'X-XSRF-TOKEN': token, 'Idempotency-Key': randomUUID() }, data })
  expect(answer.status()).toBe(201)
  return (await answer.json()) as Answer
}

export async function newCustomer(page: Page, name: string) {
  return make<{ id: string; accounts: { id: string; number: string }[] }>(page, '/customers', {
    kind: 'INDIVIDUAL',
    name,
    segment: 'CONSUMER',
    birthDate: '1990-04-12',
    contacts: [],
    account: { kind: 'POSTPAID', cycleDay: 1 },
  })
}
