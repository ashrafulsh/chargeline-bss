import { expect, test, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { randomInt, randomUUID } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { seriousFindings } from './axe.ts'
import { newCustomer, numberEndingOn, orderLine, read, works, type Listed } from './commerce.ts'
import { count } from './database.ts'
import { signIn } from './staff.ts'

const NETWORK = fileURLToPath(new URL('../../load/netsim/session.sh', import.meta.url))
const FOLLOWS = { timeout: 15_000 }
const INBOX = 'http://127.0.0.1:21007/messages'

const network = (number: string, ...step: string[]) => execFileSync(NETWORK, [number, ...step], { encoding: 'utf8' })

async function readBy(page: Page, address: string) {
  const answer = await page.request.get(`${INBOX}?limit=1000`, { headers: { accept: 'application/json' } })
  const { items } = (await answer.json()) as Listed<{ letter: { to: string; channel: string; body: string } }>
  return items.filter(({ letter }) => letter.to === address && letter.channel === 'SMS').map(({ letter }) => letter.body)
}

test('roaming stops at 50.00, and goes on after the customer agreed', async ({ page }) => {
  test.slow()
  await signIn(page, 'nadia.agent', '/console/customers')
  const mobile = `+4915550${String(randomInt(100_000, 1_000_000))}`
  const customer = await newCustomer(page, `Roaming Marquardt ${randomUUID().slice(0, 8)}`, 'POSTPAID', [{ kind: 'PHONE', value: mobile }])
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

  await expect.poll(async () => (await readBy(page, mobile)).length, FOLLOWS).toBe(2)
  const [stopped, near] = await readBy(page, mobile)
  expect(near).toContain('you have spent 40.00 EUR on roaming. It stops at 50.00 EUR.')
  expect(stopped).toContain('your roaming has reached the cap of 50.00 EUR and has stopped')

  await page.goto(`/console/customers/${customer.id}?tab=accounts`)
  await page.getByRole('link', { name: 'See the messages' }).click()
  const list = page.getByRole('table', { name: 'Messages' })
  await expect(list.getByRole('row').filter({ hasText: 'A spending cap is near' })).toContainText('Sent')
  await expect(list.getByRole('row').filter({ hasText: 'A spending cap is reached' })).toContainText('Sent')
  expect(await seriousFindings(page)).toEqual([])
})
