import { expect, test, type Page } from '@playwright/test'
import { randomInt, randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { choose } from './choose.ts'
import { count } from './database.ts'
import { signIn } from './staff.ts'

const COMMERCE = '/api/commerce/v1'

interface Listed<Row> {
  items: Row[]
}

const digits = (length: number) => Array.from({ length }, () => randomInt(10)).join('')

async function read<Answer>(page: Page, path: string) {
  const answer = await page.request.get(`${COMMERCE}${path}`)
  expect(answer.ok()).toBe(true)
  return (await answer.json()) as Answer
}

async function make<Answer>(page: Page, path: string, data: object) {
  const token = (await page.context().cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const answer = await page.request.post(`${COMMERCE}${path}`, { headers: { 'X-XSRF-TOKEN': token, 'Idempotency-Key': randomUUID() }, data })
  expect(answer.status()).toBe(201)
  return (await answer.json()) as Answer
}

async function newLine(page: Page, name: string) {
  const customer = await make<{ accounts: { id: string }[] }>(page, '/customers', {
    kind: 'INDIVIDUAL',
    name,
    segment: 'CONSUMER',
    birthDate: '1990-04-12',
    contacts: [],
    account: { kind: 'POSTPAID', cycleDay: 1 },
  })
  const offers = await read<Listed<{ code: string; versionId: string }>>(page, '/sellable-offerings?channel=STAFF&segment=CONSUMER&limit=100')
  const held = await make<{ numbers: { id: string; number: string }[] }>(page, '/numbers/reservations', { count: 1 })
  const cards = await read<Listed<{ id: string }>>(page, '/sims?state=AVAILABLE&limit=1')
  const line = await make<{ id: string }>(page, '/subscriptions', {
    accountId: customer.accounts[0]?.id,
    offeringVersionId: offers.items.find(({ code }) => code === 'LK-POST-20')?.versionId,
    numberId: held.numbers[0]?.id,
    simId: cards.items[0]?.id,
  })
  return { id: line.id, number: held.numbers[0]?.number ?? '' }
}

test('an agent changes the plan of a line, adds an extra, suspends, resumes and ends it', async ({ page }) => {
  test.slow()
  const name = `Runa Holt ${randomUUID().slice(0, 8)}`
  await signIn(page, 'nadia.agent', '/console/customers')
  const { id, number } = await newLine(page, name)
  await page.getByLabel('Name, account number or email address').fill(name)
  await page.getByRole('link', { name, exact: true }).click()
  await page.getByRole('link', { name: 'Accounts' }).click()
  await expect(page.getByRole('region', { name: 'Lines' }).getByText('Field 20')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('link', { name: number }).click()
  await expect(page.getByRole('heading', { level: 1, name: number })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  const dialog = page.getByRole('dialog')
  const offers = page.getByRole('region', { name: 'Offers' }).getByRole('row')
  const history = page.getByRole('region', { name: 'History' }).getByRole('row')
  await page.getByRole('button', { name: 'Change plan' }).click()
  await choose(page, 'Offer', 'Field 35, EUR\u00a042.00 a month')
  await dialog.getByRole('radio', { name: /^Now/ }).check()
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'Change plan' }).click()
  await expect(offers.nth(1)).toContainText(/Field 35.*Open/)
  await expect(offers.nth(2)).toContainText('Field 20')
  const meeting = `select count(*) from subscription_item one join subscription_item two
    on two.subscription_id = one.subscription_id and two.from_at = one.to_at where one.subscription_id = :'value'`
  expect(count('commerce', meeting, id)).toBe(1)

  await page.getByRole('button', { name: 'Add an extra' }).click()
  await choose(page, 'Offer', 'Extra 5 GiB, EUR\u00a05.99 once')
  await dialog.getByRole('button', { name: 'Add an extra' }).click()
  await expect(offers).toHaveCount(4)

  await page.getByRole('button', { name: 'Suspend' }).click()
  await expect(dialog.getByRole('radio')).toHaveCount(1)
  await dialog.getByRole('button', { name: 'Suspend' }).click()
  await expect(page.getByText('Suspended because')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Resume' }).click()
  await dialog.getByRole('button', { name: 'Resume' }).click()
  await expect(page.getByText('Suspended because')).toHaveCount(0)

  await page.getByRole('button', { name: 'End line' }).click()
  await dialog.getByRole('radio', { name: /^Now/ }).check()
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'End line' }).click()
  await expect(history.nth(1)).toContainText('Ended')
  await expect(page.getByRole('button', { name: 'Change plan' })).toHaveCount(0)
  const resting = `select count(*) from subscription s join msisdn n on n.id = s.msisdn_id join billing_account a on a.id = s.billing_account_id
    where s.id = :'value' and s.state = 'TERMINATED' and n.state = 'QUARANTINE' and a.state = 'FINAL_BILLING'`
  expect(count('commerce', resting, id)).toBe(1)
})

test('an order operator imports numbers and learns which lines of a file are wrong', async ({ page }) => {
  const block = digits(6)
  const numberAt = (place: number) => `+99957${block}${String(place).padStart(3, '0')}`
  const file = (...numbers: string[]) => ({ name: 'numbers.csv', mimeType: 'text/csv', buffer: Buffer.from(['number', ...numbers].join('\n')) })
  await signIn(page, 'emil.orders', '/console/resources/numbers')
  await expect(page.getByRole('row').nth(1)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  const dialog = page.getByRole('dialog')
  await page.getByRole('button', { name: 'Import numbers' }).click()
  await dialog.getByLabel('CSV file').setInputFiles(file(numberAt(1), '+99957letters'))
  await dialog.getByRole('button', { name: 'Import numbers' }).click()
  await expect(dialog.getByText(/^Line 3:/)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByLabel('CSV file').setInputFiles(file(...Array.from({ length: 100 }, (_, place) => numberAt(place))))
  await dialog.getByRole('button', { name: 'Import numbers' }).click()
  await expect(page.getByRole('status').filter({ hasText: '100 added.' })).toBeVisible()

  await page.getByLabel('Last digits').fill(`${block}042`)
  await expect(page.getByRole('cell', { name: numberAt(42) })).toBeVisible()
  await expect(page.getByRole('row')).toHaveCount(2)
  await page.getByRole('link', { name: 'SIM cards' }).click()
  await expect(page.getByRole('row').nth(1)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})
