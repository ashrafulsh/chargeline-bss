import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { signIn, signInWithCode } from './staff.ts'

const USERS = '/api/commerce/v1/users'

test('an agent sees the operator, no list of logins, and gets no answer about it', async ({ page }) => {
  await signIn(page, 'nadia.agent')
  await expect(page.getByRole('banner').getByText('Larkfield')).toBeVisible()
  await expect(page.getByRole('navigation', { name: 'Main' }).getByRole('link')).toHaveText(['Customers', 'Catalog', 'Orders', 'Phone numbers', 'SIM cards'])
  await page.goto('/console/users')
  await expect(page.getByText('You may not open this page')).toBeVisible()
  await expect(page.getByText('user.manage')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect((await page.request.get(USERS)).status()).toBe(403)
})

test('an agent of another operator gets no list either', async ({ page }) => {
  await signIn(page, 'sam.agent')
  const answer = await page.request.get(USERS)
  expect(answer.status()).toBe(403)
  expect(await answer.json()).toMatchObject({ permission: 'user.manage' })
})

async function loginsAfter(page: Page, step: () => Promise<unknown>) {
  const answer = page.waitForResponse((response) => new URL(response.url()).pathname === USERS && response.request().method() === 'GET')
  await step()
  const { items } = (await (await answer).json()) as { items: { username: string }[] }
  return items.map((user) => user.username)
}

async function turnTo(page: Page, username: string, step: () => Promise<unknown>) {
  let names = await loginsAfter(page, step)
  while (!names.includes(username)) names = await loginsAfter(page, () => page.getByRole('button', { name: 'Next page' }).click())
}

async function hire(page: Page, username: string) {
  await page.getByRole('link', { name: 'Add a login' }).click()
  await page.getByRole('button', { name: 'Create login' }).click()
  await expect(page.getByLabel('First name')).toBeFocused()
  const label = await page.getByText('First name', { exact: true }).boundingBox()
  const head = await page.getByRole('banner').first().boundingBox()
  expect(label?.y).toBeGreaterThanOrEqual(head?.height ?? 0)
  await page.getByLabel('First name').fill('Ida')
  await page.getByLabel('Last name').fill('Berg')
  await page.getByLabel('Username').fill(username)
  await page.getByRole('checkbox', { name: /^Agent Serves/ }).check()
  await expect(page.locator('.ant-form-item-explain-error')).toHaveCount(0)
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Create login' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Login created' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  return page.getByRole('definition').nth(1).locator('span[title]').innerText()
}

test('an administrator adds a login, the person starts to work, and a lock ends it', async ({ page, browser }) => {
  test.slow()
  const username = `ida.${randomUUID().slice(0, 8)}`
  await signInWithCode(page, 'admin.larkfield', '/console/users')
  await expect(page.getByRole('heading', { level: 1, name: 'Staff logins' })).toBeVisible()
  await expect(page.getByRole('row').nth(1)).toBeVisible()
  await turnTo(page, 'nadia.agent', () => page.reload())
  await expect(page.getByRole('row', { name: /nadia\.agent/ })).toBeVisible()
  await expect(page.getByRole('row', { name: /sam\.agent/ })).toHaveCount(0)
  expect(await seriousFindings(page)).toEqual([])
  const first = await hire(page, username)

  const theirs = await (await browser.newContext()).newPage()
  await theirs.goto('/console')
  await theirs.getByRole('textbox', { name: 'Username' }).fill(username)
  await theirs.getByRole('textbox', { name: 'Password' }).fill(first)
  await theirs.getByRole('button', { name: 'Sign In' }).click()
  const own = `Own-${randomUUID()}`
  await theirs.getByRole('textbox', { name: 'New Password' }).fill(own)
  await theirs.getByRole('textbox', { name: 'Confirm password' }).fill(own)
  await theirs.getByRole('button', { name: 'Submit' }).click()
  await expect(theirs.getByText('Ida Berg')).toBeVisible()
  expect((await theirs.request.get('/auth/me')).status()).toBe(200)

  await turnTo(page, 'admin.larkfield', () => page.getByRole('link', { name: 'Back to staff logins' }).click())
  await expect(page.getByRole('row', { name: /admin\.larkfield/ })).toBeVisible()
  await turnTo(page, username, () => page.reload())
  const theirRow = page.getByRole('row', { name: username })
  await theirRow.click()
  await page.getByLabel('Last name').fill('Berggren')
  await page.getByRole('button', { name: 'Save name' }).click()
  await expect(page.getByText('Name saved.')).toBeVisible()
  await expect(page.getByRole('row', { name: `Ida Berggren ${username}` })).toBeVisible()
  expect((await theirs.request.get('/auth/me')).status()).toBe(200)
  await page.getByRole('button', { name: 'Lock login' }).click()
  await page.getByRole('dialog', { name: `Lock login: ${username}` }).getByRole('button', { name: 'Lock login' }).click()
  await expect(page.getByRole('button', { name: 'Unlock login' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await expect(async () => {
    expect((await theirs.request.get('/auth/me')).status()).toBe(401)
  }).toPass({ timeout: 10_000 })
})
