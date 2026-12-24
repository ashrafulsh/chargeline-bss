import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { changeWhatTheServerKnows, codeField, giveCode, givePassword, signIn } from './staff.ts'

const SESSION = '__Host-cl-session'

const STAFF = [
  { username: 'lena.catalog', name: 'Lena Aldous', withCode: false },
  { username: 'nadia.agent', name: 'Nadia Brook', withCode: false },
  { username: 'otto.supervisor', name: 'Otto Crane', withCode: true },
  { username: 'emil.orders', name: 'Emil Dorn', withCode: false },
  { username: 'tomas.billing', name: 'Tomas Ekdal', withCode: true },
  { username: 'greta.finance', name: 'Greta Falk', withCode: true },
  { username: 'ravi.assurance', name: 'Ravi Goran', withCode: true },
  { username: 'ines.auditor', name: 'Ines Holt', withCode: true },
  { username: 'admin.larkfield', name: 'Ada Larkin', withCode: true },
  { username: 'sam.agent', name: 'Sam Quill', withCode: false },
  { username: 'ops.admin', name: 'Petra Stein', withCode: true },
]

const FIRST_PAGE: Record<string, string> = {
  'admin.larkfield': 'Staff logins',
  'ines.auditor': 'Audit trail',
  'ops.admin': 'Dead letters',
  'lena.catalog': 'Catalog',
  'ravi.assurance': 'Catalog',
}

for (const { username, name, withCode } of STAFF) {
  test(`${username} signs in ${withCode ? 'with a one-time code' : 'with a password'}`, async ({ page }) => {
    test.slow()
    await page.goto('/console')
    await givePassword(page, username)
    if (withCode) {
      await expect(codeField(page)).toBeVisible()
      await giveCode(page, username)
    }
    await expect(page.getByRole('heading', { level: 1, name: FIRST_PAGE[username] ?? 'Customers' })).toBeVisible()
    await expect(page.getByText(name, { exact: true })).toBeVisible()
  })
}

test('after a sign-out the old session is worth nothing', async ({ page, context }) => {
  await signIn(page, 'nadia.agent')
  const old = (await context.cookies()).filter(({ name }) => name === SESSION)
  expect(old).toHaveLength(1)

  await page.getByRole('button', { name: 'Sign out' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'You are signed out' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await context.addCookies(old)
  expect((await page.request.get('/auth/me')).status()).toBe(401)
  await page.getByRole('link', { name: 'Sign in' }).click()
  await expect(page.getByRole('textbox', { name: 'Password' })).toBeVisible()
})

test('a session that ends in the middle of the work brings the person back to the same page', async ({ page, context }) => {
  await changeWhatTheServerKnows(page, (person) => ({ ...person, permissions: ['user.manage'] }))
  await signIn(page, 'nadia.agent', '/console/users/new?q=a%26b')
  await context.clearCookies({ name: SESSION })
  await page.getByLabel('First name').fill('Too')
  await page.getByLabel('Last name').fill('Late')
  await page.getByLabel('Username').fill('too.late')
  await page.getByRole('checkbox', { name: /^Agent Serves/ }).check()
  await page.getByRole('button', { name: 'Create login' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Your session has ended' })).toBeVisible()
  await page.getByRole('link', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'New staff login' })).toBeVisible()
  expect(new URL(page.url()).search).toBe('?q=a%26b')
})

test('another site cannot use the login to send a person away', async ({ page }) => {
  await changeWhatTheServerKnows(page, (person) => ({ ...person, permissions: ['dashboard.use'] }))
  await signIn(page, 'nadia.agent', '/auth/login?return=https://evil.example')
  expect(page.url()).toBe('http://localhost:21000/console')
})

test('the login page fits on a phone and works with the keyboard', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/login?reason=expired&return=/care')
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  expect(await seriousFindings(page)).toEqual([])
  await page.keyboard.press('Tab')
  await expect(page.getByRole('link', { name: 'Sign in' })).toBeFocused()
  await page.keyboard.press('Enter')
  await givePassword(page, 'nadia.agent')
  await expect(page.getByRole('heading', { level: 1, name: 'Self-care' })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
})
