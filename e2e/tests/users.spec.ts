import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { giveCode, givePassword, signIn } from './staff.ts'

const USERS = '/api/commerce/v1/users'

test('an agent sees the operator, no list of logins, and gets no answer about it', async ({ page }) => {
  await signIn(page, 'nadia.agent')
  await expect(page.getByRole('banner').getByText('Larkfield')).toBeVisible()
  await expect(page.getByRole('navigation', { name: 'Main' }).getByRole('link')).toHaveText(['Service notices'])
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
  await page.goto('/console/users')
  await givePassword(page, 'admin.larkfield')
  await giveCode(page, 'admin.larkfield')
  await expect(page.getByRole('heading', { level: 1, name: 'Staff logins' })).toBeVisible()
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

  await page.getByRole('link', { name: 'Back to staff logins' }).click()
  await expect(page.getByRole('row', { name: /admin\.larkfield/ })).toBeVisible()
  const { items } = (await (await page.request.get(`${USERS}?limit=100`)).json()) as { items: { username: string }[] }
  const place = items.findIndex((login) => login.username === username)
  expect(place).toBeGreaterThanOrEqual(0)
  await page.goto(`/console/users?after=${String(place)}`)
  await page.getByRole('row', { name: username }).click()
  await page.getByRole('button', { name: 'Lock login' }).click()
  await page.getByRole('dialog', { name: `Lock login: ${username}` }).getByRole('button', { name: 'Lock login' }).click()
  await expect(page.getByRole('button', { name: 'Unlock login' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await expect(async () => {
    expect((await theirs.request.get('/auth/me')).status()).toBe(401)
  }).toPass({ timeout: 10_000 })
})
