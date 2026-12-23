import { expect, test } from '@playwright/test'
import { signIn } from './staff.ts'

test('a tab that stayed open does not work on for another person', async ({ context, page }) => {
  await signIn(page, 'nadia.agent')
  await expect(page.getByText('Nadia Brook')).toBeVisible()
  const second = await context.newPage()
  await second.goto('/console')
  await second.getByRole('button', { name: 'Sign out' }).click()
  await expect(second.getByRole('heading', { level: 1, name: 'You are signed out' })).toBeVisible()
  await signIn(second, 'lena.catalog')
  await expect(second.getByText('Lena Aldous')).toBeVisible()
  await page.evaluate(() => dispatchEvent(new Event('focus')))
  await expect(page.getByText('Lena Aldous')).toBeVisible()
  await expect(page.getByText('Nadia Brook')).toBeHidden()
})
