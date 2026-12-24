import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { count } from './database.ts'
import { signIn, signInWithCode } from './staff.ts'

const CUSTOMERS = '/api/commerce/v1/customers'
const SEARCH = 'Name, account number or email address'

async function choose(page: Page, field: string, option: string) {
  await page.getByRole('combobox', { name: field, exact: true }).click()
  await page.locator('.ant-select-dropdown:visible').getByTitle(option, { exact: true }).click()
}

async function create(page: Page, name: string, email: string) {
  await page.getByRole('link', { name: 'New customer' }).click()
  await page.getByLabel('Name', { exact: true }).fill(name)
  await page.getByLabel('Birth date').fill('1990-04-12')
  await page.getByRole('button', { name: 'Continue' }).click()
  await page.getByLabel('Email address').fill(email)
  await page.getByRole('button', { name: 'Continue' }).click()
  await expect(page.getByLabel('Period begins on day')).toHaveValue('1')
}

test('an agent creates a customer, finds them by address and sees nothing private', async ({ page }) => {
  test.slow()
  const mark = randomUUID().slice(0, 8)
  const [name, email] = [`Erna Vale ${mark}`, `erna.${mark}@example.com`]
  const addresses: string[] = []
  page.on('request', (request) => addresses.push(request.url()))
  await signIn(page, 'nadia.agent', '/console/customers')
  await expect(page.getByRole('row').nth(1)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await create(page, name, email)
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Create customer' }).click()
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  const id = new URL(page.url()).pathname.split('/').pop() ?? ''
  await page.getByRole('link', { name: 'Contacts' }).click()
  await expect(page.getByText('e***@example.com')).toBeVisible()
  await expect(page.getByRole('button', { name: /^Show/ })).toHaveCount(0)
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('link', { name: 'Accounts' }).click()
  await expect(page.getByRole('region', { name: /^Account LK-1\d{5}$/ })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await page.goto('/console/customers')
  await page.getByLabel(SEARCH).fill(email)
  await page.getByRole('link', { name, exact: true }).click()
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible()
  await page.goto('/console/customers')
  await create(page, `${name} again`, email.toUpperCase())
  await page.getByRole('button', { name: 'Create customer' }).click()
  await expect(page.getByRole('region', { name: 'Customers who look the same' }).getByRole('link', { name })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  expect(addresses.filter((address) => address.toLowerCase().includes(`erna.${mark}`))).toEqual([])
  const token = (await page.context().cookies()).find(({ name: cookie }) => cookie === '__Host-cl-csrf')?.value ?? ''
  const refused = await page.request.post(`${CUSTOMERS}/${id}/reveal`, {
    headers: { 'X-XSRF-TOKEN': token },
    data: { field: 'BIRTH_DATE', reason: 'IDENTITY_CHECK' },
  })
  expect(refused.status()).toBe(403)
  expect(await refused.json()).toMatchObject({ permission: 'customer.reveal-sensitive' })
})

test('a supervisor shows a value with a reason, closes the customer and erases them', async ({ page }) => {
  test.slow()
  const mark = randomUUID().slice(0, 8)
  const name = `Olaf Brink ${mark}`
  await signInWithCode(page, 'otto.supervisor', '/console/customers')
  await create(page, name, `olaf.${mark}@example.com`)
  await page.getByRole('button', { name: 'Create customer' }).click()
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible()
  const id = new URL(page.url()).pathname.split('/').pop() ?? ''

  await page.getByRole('button', { name: 'Show birth date' }).click()
  const show = page.getByRole('dialog', { name: 'Show: birth date' })
  await expect(show.getByRole('button', { name: 'Show' })).toBeDisabled()
  expect(await seriousFindings(page)).toEqual([])
  await choose(page, 'Reason', 'Identity check')
  await show.getByRole('button', { name: 'Show' }).click()
  await expect(page.getByText('1990-04-12')).toBeVisible()
  const reveals = "select count(*) from audit_entry where action = 'customer.reveal' and subject_id = :'value'"
  expect(count('commerce', reveals, id)).toBe(1)
  expect(count('commerce', `${reveals} and (after::text like '%1990-04-12%' or reason like '%1990%')`, id)).toBe(0)

  await page.getByRole('link', { name: 'Accounts' }).click()
  await page.getByRole('button', { name: 'Start final billing' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Start final billing' }).click()
  await page.getByRole('button', { name: 'Close account' }).click()
  await page.getByRole('dialog', { name: /^Close account/ }).getByRole('button', { name: 'Close account' }).click()
  await expect(page.getByRole('button', { name: 'Close account' })).toHaveCount(0)
  await page.getByRole('link', { name: 'Overview' }).click()
  await page.getByRole('button', { name: 'Close customer' }).click()
  await page.getByRole('dialog', { name: /^Close customer/ }).getByRole('button', { name: 'Close customer' }).click()

  await page.getByRole('button', { name: 'Erase personal data' }).click()
  const erase = page.getByRole('dialog', { name: `Erase personal data: ${name}` })
  await choose(page, 'Reason', 'The customer asked for it')
  await erase.getByLabel('Type the name of the customer').fill(name)
  expect(await seriousFindings(page)).toEqual([])
  await erase.getByRole('button', { name: 'Erase personal data' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Erased customer' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(count('commerce', "select count(*) from contact_point where customer_id = :'value' and (value_enc is not null or token is not null)", id)).toBe(0)
})
