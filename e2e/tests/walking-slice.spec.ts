import { AxeBuilder } from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { count } from './database.ts'

const stored = "select count(*) from service_notice where body = :'value'"
const delivered = "select count(*) from service_notice n join notice_delivery d on d.notice_id = n.id where n.body = :'value'"

let browserErrors: string[] = []

test.beforeEach(({ page }) => {
  browserErrors = []
  page.on('console', (message) => {
    if (message.type() === 'error') browserErrors.push(message.text())
  })
  page.on('pageerror', (error) => browserErrors.push(error.message))
})

async function post(page: Page, text: string) {
  await page.getByRole('textbox', { name: 'Notice' }).fill(text)
  await page.getByRole('button', { name: 'Post notice' }).click()
}

async function seriousFindings(page: Page) {
  const { violations } = await new AxeBuilder({ page }).analyze()
  return violations.filter(({ impact }) => impact === 'serious' || impact === 'critical').flatMap(({ id, nodes }) => nodes.map(({ html }) => ({ id, html })))
}

test('a posted notice is stored once and becomes delivered', async ({ page }) => {
  const text = `Planned work on Sunday ${randomUUID()}`
  await page.goto('/console')
  await post(page, text)

  await expect(page.getByRole('row', { name: text })).toContainText('delivered', { timeout: 5000 })
  await expect(page.getByRole('textbox', { name: 'Notice' })).toHaveValue('')
  expect(count('commerce', stored, text)).toBe(1)
  expect(count('commerce', delivered, text)).toBe(1)
  expect(await seriousFindings(page)).toEqual([])
  expect(browserErrors).toEqual([])
})

test('markup in a notice is shown as text', async ({ page }) => {
  const text = `<img src=x onerror="document.title='broken'"> ${randomUUID()}`
  await page.goto('/console')
  await post(page, text)

  await expect(page.getByRole('row').filter({ hasText: text })).toBeVisible()
  await expect(page).toHaveTitle('Chargeline')
  expect(browserErrors).toEqual([])
})

test('a notice that is too long stays in the form and is not stored', async ({ page }) => {
  const text = `${randomUUID()} ${'x'.repeat(280)}`
  await page.goto('/console')
  await post(page, text)

  await expect(page.getByText('Use at most 280 characters, this has 317.')).toBeVisible()
  await expect(page.getByRole('textbox', { name: 'Notice' })).toHaveValue(text)
  expect(count('commerce', stored, text)).toBe(0)
  expect(await seriousFindings(page)).toEqual([])
})

test('a direct link opens the self-care page', async ({ page }) => {
  await page.goto('/care')

  await expect(page.getByRole('heading', { level: 1, name: 'Self-care' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(browserErrors).toEqual([])
})
