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

test('roaming stops at 50.00, and goes on after the customer agreed', async ({ page }) => {
  test.slow()
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, `Roaming Marquardt ${randomUUID().slice(0, 8)}`)
  const account = customer.accounts[0]?.id ?? ''
  const { id: numberId, number } = await numberEndingOn(page, works)
  const { id: order } = await orderLine(page, account, 'LK-POST-35', numberId)
  await expect.poll(async () => (await read<{ state: string }>(page, `/orders/${order}`)).state, { timeout: 30_000 }).toBe('COMPLETED')
  const made = `select count(*) from bucket where kind = 'CAP' and account_id = :'value'`
  await expect.poll(() => count('charging', made, account), { timeout: 30_000 }).toBe(1)

  await page.goto(`/console/customers/${customer.id}?tab=balances`)
  const cap = page.getByRole('region', { name: 'Roaming cap' })
  await expect(cap).toContainText('Usage stops when the cap is reached.')

  const roamed = network(number, 'roaming')
  expect(roamed).toContain('"finalUnitAction": "TERMINATE"')
  expect(roamed).toContain('"totalVolume": 5120000')
  await expect(cap).toContainText('49.90', FOLLOWS)
  expect(network(number, 'update', '5120000B')).toContain('QUOTA_LIMIT_REACHED')
  await expect(cap).toContainText('Reached. This usage has stopped.', FOLLOWS)
  const spent = `select coalesce(sum(net), 0) from charge where source = 'SESSION' and account_id = :'value'`
  expect(count('charging', spent, account)).toBe(50)
  expect(await seriousFindings(page)).toEqual([])

  await cap.getByRole('button', { name: 'Lift the cap' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('Usage goes on past')
  expect(await seriousFindings(page)).toEqual([])
  await dialog.getByRole('button', { name: 'Lift the cap' }).click()
  await expect(cap).toContainText('usage goes on past the cap.')
  await expect(cap.getByRole('button', { name: 'Lift the cap' })).toHaveCount(0)

  const told = `select count(*) from session_notice n join charging_session s on s.id = n.session_id
    where s.account_id = :'value' and n.kind = 'REAUTHORIZATION' and n.state = 'TOLD'`
  await expect.poll(() => count('charging', told, account), FOLLOWS).toBe(1)
  expect(network(number, 'update', '0B')).toContain('"grantedUnit"')
  network(number, 'release', '51200000B')
  await expect(cap).toContainText('51.00', FOLLOWS)
  expect(count('charging', spent, account)).toBe(51)
  expect(count('charging', `select count(*) from cap_consent where account_id = :'value'`, account)).toBe(1)
  expect(count('charging', `select granted from bucket where kind = 'CAP' and account_id = :'value'`, account)).toBe(50)
})
