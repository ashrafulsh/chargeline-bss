import { expect, test, type Page } from '@playwright/test'
import { randomInt, randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { choose } from './choose.ts'
import { newCustomer, numberEndingOn, orderLine, read, works } from './commerce.ts'
import { count } from './database.ts'
import { signIn, signInWithCode } from './staff.ts'

const WALLET = `select (granted - used - reserved) * 100 from bucket where kind = 'WALLET' and account_id = :'value'`

async function walletIs(account: string, cents: number) {
  await expect.poll(() => count('charging', WALLET, account), { timeout: 30_000 }).toBe(cents)
}

async function buys(page: Page, line: string) {
  await page.goto(`/console/subscriptions/${line}`)
  await page.getByRole('button', { name: 'Add an extra' }).click()
  await choose(page, 'Offer', 'Extra 5 GiB, EUR\u00a05.99 once')
  await page.getByRole('dialog').getByRole('button', { name: 'Add an extra' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
}

test('two people fill a wallet, and the wallet pays for what is ordered', async ({ page, browser }) => {
  test.slow()
  const name = `Tobias Holt ${randomUUID().slice(0, 8)}`
  const cents = randomInt(2000, 10_000)
  const amount = (cents / 100).toFixed(2)
  const reason = `The shop took cash ${randomUUID().slice(0, 8)}`
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, name, 'PREPAID')
  const account = customer.accounts[0]?.id ?? ''
  await walletIs(account, 0)

  await page.goto(`/console/customers/${customer.id}?tab=balances`)
  const wallet = page.getByRole('region', { name: 'Wallet' })
  await expect(wallet).toContainText('EUR\u00a00.00', { timeout: 15_000 })
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Change balance' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Amount').fill(amount)
  await choose(page, 'Reason', 'Goodwill')
  await dialog.getByLabel('Note for the person who approves').fill(reason)
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'Change balance' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'waits for the approval' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Approvals' })).toHaveCount(0)
  expect(count('charging', WALLET, account)).toBe(0)

  const other = await browser.newContext()
  const otto = await other.newPage()
  await signInWithCode(otto, 'otto.supervisor', '/console/approvals')
  const waiting = otto.getByRole('row').filter({ hasText: `+EUR\u00a0${amount}` })
  await waiting.last().getByText(`+EUR\u00a0${amount}`).click()
  await expect(otto.getByText(reason)).toBeVisible()
  expect(await seriousFindings(otto)).toEqual([])
  await otto.getByRole('button', { name: 'Approve' }).click()
  await otto.getByRole('dialog').last().getByRole('button', { name: 'Approve' }).click()
  await expect(otto.getByRole('status').filter({ hasText: 'The change was approved.' })).toBeVisible()
  await other.close()
  await walletIs(account, cents)
  const people = `select count(distinct actor_id) from audit_entry
    where subject_type = 'balance-change' and subject_id in (select id::text from balance_change_request where account_id = :'value')`
  expect(count('charging', people, account)).toBe(2)

  await page.reload()
  await expect(wallet).toContainText(`EUR\u00a0${amount}`)
  await expect(page.getByRole('row').filter({ hasText: `EUR\u00a0${amount}` })).toHaveCount(1)

  const { id: number } = await numberEndingOn(page, works)
  const { id: order } = await orderLine(page, account, 'LK-PRE-10', number)
  await expect.poll(async () => (await read<{ state: string }>(page, `/orders/${order}`)).state, { timeout: 30_000 }).toBe('COMPLETED')
  await expect.poll(() => count('charging', `select count(*) from charge where source = 'RENEWAL' and account_id = :'value'`, account), { timeout: 30_000 }).toBe(1)
  const { items } = await read<{ items: { subscriptionId: string }[] }>(page, `/orders/${order}`)
  const line = items[0]?.subscriptionId ?? ''

  const before = count('charging', WALLET, account)
  await buys(page, line)
  await walletIs(account, before - 599)
  const given = `select count(*) from bucket where account_id = :'value' and kind = 'ALLOWANCE' and granted = 5368709120`
  await expect.poll(() => count('charging', given, account), { timeout: 30_000 }).toBe(1)
  expect(count('charging', 'select count(*) from verify_buckets() where :\'value\' is not null', account)).toBe(0)

  await expect(async () => {
    await page.goto(`/console/customers/${customer.id}?tab=balances`)
    await expect(page.getByRole('region', { name: 'Data, Extra 5 GiB' })).toContainText('5 GiB', { timeout: 2_000 })
  }).toPass({ timeout: 15_000 })
  expect(await seriousFindings(page)).toEqual([])
})

test('an extra that the wallet cannot pay ends the order and takes nothing', async ({ page }) => {
  test.slow()
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, `Tobias Berg ${randomUUID().slice(0, 8)}`, 'PREPAID')
  const account = customer.accounts[0]?.id ?? ''
  const { id: number } = await numberEndingOn(page, works)
  const { id: order } = await orderLine(page, account, 'LK-PRE-10', number)
  await expect.poll(async () => (await read<{ state: string }>(page, `/orders/${order}`)).state, { timeout: 30_000 }).toBe('COMPLETED')
  const { items } = await read<{ items: { subscriptionId: string }[] }>(page, `/orders/${order}`)
  await walletIs(account, 0)

  await buys(page, items[0]?.subscriptionId ?? '')
  const refused = `select count(*) from product_order where billing_account_id = :'value' and state = 'FAILED'`
  await expect.poll(() => count('commerce', refused, account), { timeout: 30_000 }).toBe(1)

  await page.goto('/console/orders')
  await page.getByRole('row').filter({ hasText: customer.accounts[0]?.number ?? '' }).filter({ hasText: 'Failed' }).getByRole('link').first().click()
  await expect(page.getByText('The wallet has too little. Add money and order again.')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(count('charging', WALLET, account)).toBe(0)
})
