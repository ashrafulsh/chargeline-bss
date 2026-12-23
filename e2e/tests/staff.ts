import { expect, type Page } from '@playwright/test'
import { createHmac } from 'node:crypto'
import { readFileSync } from 'node:fs'

interface Login {
  password: string
  seed: string
}

const logins = JSON.parse(readFileSync(new URL('../../.local/secrets/demo_staff.json', import.meta.url), 'utf8')) as Record<string, Login>

const STEP = 30_000

function loginOf(username: string) {
  const login = logins[username]
  if (!login) throw new Error(`${username} is not in the demo staff`)
  return login
}

function oneTimeCode(username: string) {
  const counter = Buffer.alloc(8)
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / STEP)))
  const digest = createHmac('sha1', loginOf(username).seed).update(counter).digest()
  const number = digest.readUInt32BE((digest.at(-1) ?? 0) & 15) & 0x7fffffff
  return String(number % 1_000_000).padStart(6, '0')
}

export async function givePassword(page: Page, username: string) {
  await page.getByRole('textbox', { name: 'Username' }).fill(username)
  await page.getByRole('textbox', { name: 'Password' }).fill(loginOf(username).password)
  await page.getByRole('button', { name: 'Sign In' }).click()
}

export async function giveCode(page: Page, username: string) {
  await expect(async () => {
    if (await codeField(page).isVisible()) {
      await codeField(page).fill(oneTimeCode(username))
      await page.getByRole('button', { name: 'Sign In' }).click()
    }
    await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible({ timeout: 3000 })
  }).toPass({ intervals: [10_000], timeout: 80_000 })
}

export async function signInWithCode(page: Page, username: string, path = '/console') {
  await page.goto(path)
  await givePassword(page, username)
  await giveCode(page, username)
}

export async function changeWhatTheServerKnows(page: Page, changed: (person: Record<string, unknown>) => Record<string, unknown>) {
  await page.route('**/auth/me', async (route) => {
    const response = await route.fetch()
    await route.fulfill(response.ok() ? { response, json: changed((await response.json()) as Record<string, unknown>) } : { response })
  })
}

export function codeField(page: Page) {
  return page.getByRole('textbox', { name: 'One-time code' })
}

export async function signIn(page: Page, username: string, path = '/console') {
  await page.goto(path)
  await givePassword(page, username)
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible()
}
