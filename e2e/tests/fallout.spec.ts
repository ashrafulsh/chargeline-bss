import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { newCustomer, numberEndingOn, orderLine, works } from './commerce.ts'
import { count } from './database.ts'
import { signIn } from './staff.ts'

test('an order operator finds a stuck order, changes its number and sees it complete', async ({ page }) => {
  test.slow()
  const name = `Juno Abel ${randomUUID().slice(0, 8)}`
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, name)
  const refused = await numberEndingOn(page, (number) => number.endsWith('99'), '99')
  const order = await orderLine(page, customer.accounts[0]?.id, 'LK-POST-20', refused.id)
  await page.goto(`/console/orders/${order.id}`)
  await expect(page.getByText('This order is stuck:')).toBeVisible({ timeout: 10_000 })
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('link', { name: 'number refused' }).click()
  await expect(page.getByRole('heading', { level: 1, name: `Number refused: ${order.number}` })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Change number' })).toHaveCount(0)
  await page.getByRole('button', { name: 'Sign out' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'You are signed out' })).toBeVisible()

  await signIn(page, 'emil.orders', '/console/fallout')
  const row = page.getByRole('row').filter({ hasText: name })
  await expect(row).toContainText('Number refused')
  expect(await seriousFindings(page)).toEqual([])
  await row.getByRole('link', { name: order.number }).click()
  await page.getByRole('button', { name: 'Take this case' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Take this case' }).click()
  await expect(page.getByText('Somebody works on it')).toBeVisible()
  await expect(dialog).toHaveCount(0)

  const other = await numberEndingOn(page, works)
  await page.getByRole('button', { name: 'Change number' }).click()
  await dialog.getByRole('combobox', { name: 'Number' }).fill(other.number.slice(-4))
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({ hasText: other.number }).click()
  await dialog.getByLabel('Reason, kept with the change').fill('The network refuses the old number')
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'Change number' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'The repair was taken.' })).toBeVisible()
  await expect(page.getByText('Solved', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('table', { name: 'Steps' }).getByText('Tell the customer').locator('..')).toContainText('Done', { timeout: 20_000 })
  expect(await seriousFindings(page)).toEqual([])

  const repaired = `select count(*) from fallout_case f join product_order r on r.id = f.order_id
    join product_order_item i on i.order_id = r.id join subscription s on s.id = i.subscription_id
    where r.id = :'value' and f.state = 'RESOLVED' and r.state = 'COMPLETED' and s.state = 'ACTIVE' and s.msisdn_id = '${other.id}'`
  expect(count('commerce', repaired, order.id)).toBe(1)
  expect(count('commerce', `select count(*) from msisdn where id = :'value' and state = 'AVAILABLE'`, refused.id)).toBe(1)
})
