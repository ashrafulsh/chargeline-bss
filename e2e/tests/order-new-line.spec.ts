import { expect, test, type Page } from '@playwright/test'
import { randomInt, randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { choose } from './choose.ts'
import { newCustomer } from './commerce.ts'
import { count } from './database.ts'
import { signIn } from './staff.ts'

async function pickByLastDigits(page: Page, field: string) {
  const digits = String(randomInt(10, 97))
  const box = page.getByRole('combobox', { name: field, exact: true })
  await box.click()
  await box.fill(digits)
  await page
    .locator('.ant-select-dropdown:visible .ant-select-item-option')
    .filter({ hasText: new RegExp(`${digits}$`) })
    .nth(2)
    .click()
}

async function addLine(page: Page, offer: string) {
  const dialog = page.getByRole('dialog')
  await page.getByRole('button', { name: 'Add a line' }).click()
  await choose(page, 'Offer', offer)
  await pickByLastDigits(page, 'Number')
  await pickByLastDigits(page, 'SIM card')
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'Add a line' }).click()
  await expect(dialog).toHaveCount(0)
}

test('an agent orders a main line with an extra one and sees what happens next', async ({ page }) => {
  test.slow()
  const name = `Ilse Marten ${randomUUID().slice(0, 8)}`
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, name)
  await page.goto(`/console/customers/${customer.id}?tab=accounts`)
  await page.getByRole('link', { name: 'New order' }).click()
  await expect(page.getByText('Nothing in this order yet')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  const items = page.getByRole('table', { name: 'Items' }).getByRole('row')
  await addLine(page, 'Extra line, EUR\u00a012.00 a month')
  await expect(items.nth(1)).toContainText('1. Extra line')
  await expect(items.last()).toContainText('EUR\u00a012.00')
  await page.getByRole('button', { name: 'Submit order' }).click()
  await expect(items.nth(1)).toContainText('This offer needs another one')
  expect(await seriousFindings(page)).toEqual([])

  await addLine(page, 'Field 35, EUR\u00a042.00 a month')
  await expect(items.last()).toContainText('EUR\u00a054.00')
  await page.getByRole('button', { name: 'Submit order' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'The order was sent.' })).toBeVisible()
  const steps = page.getByRole('table', { name: 'Steps' }).getByRole('row')
  await expect(steps).toHaveCount(3)
  await expect(steps.nth(1)).toContainText('After item 2')
  await expect(page.locator('.cl-under-title').getByText('Done', { exact: true })).toBeVisible({ timeout: 30_000 })
  await expect(page.getByRole('button', { name: 'Cancel order' })).toHaveCount(0)
  expect(await seriousFindings(page)).toEqual([])
  const id = new URL(page.url()).pathname.split('/').at(-1) ?? ''
  expect(count('commerce', `select count(*) from order_task where order_id = :'value' and state = 'DONE'`, id)).toBe(10)
  const active = `select count(*) from subscription s join product_order_item i on i.subscription_id = s.id
    where i.order_id = :'value' and s.state = 'ACTIVE' and s.activated_at is not null`
  expect(count('commerce', active, id)).toBe(2)

  await page.getByRole('link', { name: 'Orders' }).click()
  await expect(page.getByRole('row').filter({ hasText: name })).toContainText('Done')
  expect(await seriousFindings(page)).toEqual([])
})
