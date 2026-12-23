import { expect, test } from '@playwright/test'
import { codeField, givePassword } from './staff.ts'

test('greta.finance cannot enter without a one-time code', async ({ page }) => {
  await page.goto('/console')
  await givePassword(page, 'greta.finance')
  await expect(codeField(page)).toBeVisible()
  await page.getByRole('button', { name: 'Sign In' }).click()
  await expect(codeField(page)).toBeVisible()
  expect((await page.request.get('/auth/me')).status()).toBe(401)

  await page.goto('/console')
  await expect(page.getByRole('button', { name: 'Sign In' })).toBeVisible()
})
