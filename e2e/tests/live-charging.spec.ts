import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { seriousFindings } from './axe.ts'
import { newCustomer, numberEndingOn, orderLine, read, works } from './commerce.ts'
import { count } from './database.ts'
import { signIn } from './staff.ts'

const NETWORK = fileURLToPath(new URL('../../load/netsim/session.sh', import.meta.url))
const FOLLOWS = { timeout: 15_000 }

const network = (number: string, ...step: string[]) => execFileSync(NETWORK, [number, ...step], { encoding: 'utf8' })

test('the balance and the list of sessions follow the network without a reload', async ({ page, context }) => {
  test.slow()
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, `Live Holt ${randomUUID().slice(0, 8)}`)
  const account = customer.accounts[0]?.id ?? ''
  const { id: numberId, number } = await numberEndingOn(page, works)
  const { id: order } = await orderLine(page, account, 'LK-POST-20', numberId)
  await expect.poll(async () => (await read<{ state: string }>(page, `/orders/${order}`)).state, { timeout: 30_000 }).toBe('COMPLETED')
  const allowance = `select count(*) from bucket where kind = 'ALLOWANCE' and unit = 'BYTE' and account_id = :'value'`
  await expect.poll(() => count('charging', allowance, account), { timeout: 30_000 }).toBeGreaterThan(0)

  await page.goto(`/console/customers/${customer.id}?tab=balances`)
  const data = page.getByRole('region', { name: /^Data/ }).first()
  await expect(data).toContainText('Kept for usage0 B')

  expect(network(number, 'open')).toContain('HTTP 2 201')
  await expect(data).toContainText('Kept for usage100 MiB', FOLLOWS)
  expect(network(number, 'update', '9')).toContain('HTTP 2 200')
  await expect(data).toContainText('Used9 MiB', FOLLOWS)

  const list = await context.newPage()
  await list.goto(`/console/customers/${customer.id}?tab=balances`)
  await list.getByRole('link', { name: 'See what was used' }).click()
  const session = list.getByRole('row').filter({ hasText: number })
  await expect(session).toContainText('Home data 9 MiB')
  await expect(session).toContainText('Running')
  await session.getByText('Running').click()
  const calls = list.getByRole('dialog').getByRole('table', { name: 'Calls of the network' })
  await expect(calls.getByRole('row')).toHaveCount(3)
  expect(await seriousFindings(list)).toEqual([])

  expect(network(number, 'update', '10')).toContain('HTTP 2 200')
  await expect(calls.getByRole('row')).toHaveCount(4, FOLLOWS)
  expect(network(number, 'release', '10')).toContain('HTTP 2 204')
  expect(network(number, 'again')).toContain('HTTP 2 204')
  await expect(calls.getByRole('row')).toHaveCount(5, FOLLOWS)
  await expect(session).toContainText('Home data 29 MiB', FOLLOWS)
  await expect(session).toContainText('Ended')
  await expect(data).toContainText('Used29 MiB', FOLLOWS)
  await expect(data).toContainText('Kept for usage0 B')

  const charges = `select count(*) from charge where source = 'SESSION' and account_id = :'value'`
  expect(count('charging', charges, account)).toBe(3)
  const kept = `select coalesce(sum(reserved), 0) from bucket where account_id = :'value'`
  expect(count('charging', kept, account)).toBe(0)
})
