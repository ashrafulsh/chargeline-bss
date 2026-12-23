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

export function oneTimeCode(username: string) {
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

export function codeField(page: Page) {
  return page.getByRole('textbox', { name: 'One-time code' })
}

export async function signIn(page: Page, username: string, path = '/console') {
  await page.goto(path)
  await givePassword(page, username)
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible()
}
