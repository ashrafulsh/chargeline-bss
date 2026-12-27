import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { signIn, signInWithCode } from './staff.ts'

const TEXTS = '/console/settings/templates'

test('an administrator reads a text with sample values, and a wrong placeholder is named', async ({ page }) => {
  await signInWithCode(page, 'admin.larkfield', TEXTS)
  const table = page.getByRole('table', { name: 'Message texts' })
  await expect(table.getByRole('row').filter({ hasText: 'A spending cap is near' }).filter({ hasText: 'SMS' })).toContainText('At once, at night too')
  expect(await seriousFindings(page)).toEqual([])
  await table.getByRole('row').filter({ hasText: 'A line is active' }).first().click()
  const drawer = page.getByRole('dialog')
  await drawer.getByLabel('Text').fill('Hello {{customer}}, <b>{{7*7}}</b>')
  await drawer.getByRole('button', { name: 'Show with sample values' }).click()
  await expect(drawer.getByRole('status').getByText(/^Hello [^{]+, <b>\{\{7\*7\}\}<\/b>$/)).toBeVisible()
  await drawer.getByLabel('Text').fill('Hello {{nobody}}')
  await drawer.getByRole('button', { name: 'Save text' }).click()
  await expect(drawer.getByText('There is no value {{nobody}} for this message.')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})

test('an agent may not open the texts', async ({ page }) => {
  await signIn(page, 'nadia.agent', TEXTS)
  await expect(page.getByText('You may not open this page')).toBeVisible()
  expect((await page.request.get('/api/commerce/v1/notification-templates')).status()).toBe(403)
})
