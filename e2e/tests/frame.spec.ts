import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { changeWhatTheServerKnows, signIn } from './staff.ts'

test.beforeEach(async ({ page }) => {
  await signIn(page, 'nadia.agent')
})

test('the gallery of parts is not in production', async ({ page }) => {
  await page.goto('/dev/ui')

  await expect(page.getByRole('heading', { level: 1, name: 'Page not found' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})

test('a direct link opens the self-care page', async ({ page }) => {
  const errors: string[] = []
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  page.on('pageerror', (error) => errors.push(error.message))
  await page.goto('/care')

  await expect(page.getByRole('heading', { level: 1, name: 'Self-care' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(errors).toEqual([])
})

test('a role without a page of its own is told so', async ({ page }) => {
  await changeWhatTheServerKnows(page, (person) => ({ ...person, permissions: ['dashboard.use'] }))
  await page.goto('/console')
  await expect(page.getByRole('heading', { level: 1, name: 'Nothing here for you yet' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})

test('the page fits on a phone and everything can be reached with the keyboard', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await changeWhatTheServerKnows(page, (person) => ({ ...person, permissions: ['ops.deadletter', 'user.manage'] }))
  await page.goto('/console/ops/dead-letters')
  await page.getByRole('heading', { level: 1, name: 'Dead letters' }).waitFor()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)

  await page.keyboard.press('Tab')
  await expect(page.getByRole('link', { name: 'Skip to the content' })).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(page.getByRole('button', { name: 'Open the menu' })).toBeFocused()
  await page.keyboard.press('Enter')
  await page.getByRole('dialog').getByRole('link', { name: 'Staff logins' }).press('Enter')
  await expect(page.getByRole('heading', { level: 1, name: 'Staff logins' })).toBeVisible()
  await expect(page.getByRole('dialog')).toBeHidden()
})

test.describe('for an operator in a zone with a long name', () => {
  test.use({ timezoneId: 'America/New_York', locale: 'en-GB', viewport: { width: 768, height: 900 } })
  test('a time stays on one line inside its column', async ({ page }) => {
    await page.route('**/api/commerce/**', (route) => route.fulfill({ json: { more: false, items: [{ id: 'one', target: 'commerce.probe.v1', reason: 'Refused', tries: 4, failedAt: '2026-12-01T08:05:00Z' }] } }))
    await changeWhatTheServerKnows(page, (person) => ({ ...person, permissions: ['ops.deadletter'], tenant: { slug: 'southern', name: 'Southern Cross Mobile', currency: 'NZD', zone: 'Pacific/Auckland' } }))
    await page.goto('/console')
    const time = page.getByRole('row', { name: 'commerce.probe.v1' }).locator('time')
    await expect(time).toHaveText(/GMT\+13$/)
    expect(await time.evaluate((shown) => shown.getClientRects().length)).toBe(1)
    expect(await page.locator('td').evaluateAll((cells) => cells.filter((cell) => cell.scrollWidth > cell.clientWidth).length)).toBe(0)
  })
})
