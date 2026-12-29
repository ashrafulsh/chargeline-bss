import { expect, test, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { seriousFindings } from './axe.ts'
import { choose } from './choose.ts'
import { call, newCustomer, numberEndingOn, orderLine, read, works } from './commerce.ts'
import { count } from './database.ts'
import { signIn, signInWithCode } from './staff.ts'

const NETWORK = fileURLToPath(new URL('../../load/netsim/session.sh', import.meta.url))
const FOLLOWS = { timeout: 30_000 }
const MIB = 1_048_576

const network = (number: string, ...step: string[]) => execFileSync(NETWORK, [number, ...step], { encoding: 'utf8' })

function chargingIdOf(number: string) {
  const kept = readFileSync(new URL(`../../.local/netsim/${number.slice(1)}/session.json`, import.meta.url), 'utf8')
  return String((JSON.parse(kept) as { charging: number }).charging)
}

async function confirm(page: Page, action: string, reason?: string) {
  const dialog = page.getByRole('dialog', { name: `${action}: ` })
  if (reason) await dialog.getByLabel('Reason').fill(reason)
  await dialog.getByRole('button', { name: action }).click()
}

test('usage of a session and of a file is charged once, explained, priced again by two people and taken back', async ({ page, browser }) => {
  test.setTimeout(240_000)
  await signIn(page, 'nadia.agent', '/console/customers')
  const customer = await newCustomer(page, `Usage Holt ${randomUUID().slice(0, 8)}`)
  const account = customer.accounts[0]?.id ?? ''
  const { id: numberId, number } = await numberEndingOn(page, works)
  const { id: order } = await orderLine(page, account, 'LK-POST-20', numberId)
  await expect.poll(async () => (await read<{ state: string }>(page, `/orders/${order}`)).state, FOLLOWS).toBe('COMPLETED')
  const begun = `select count(*) from bucket where kind = 'ALLOWANCE' and account_id = :'value' and valid_from <= date_trunc('second', now())`
  await expect.poll(() => count('charging', begun, account), FOLLOWS).toBeGreaterThan(0)
  await expect.poll(() => count('mediation', `select count(*) from identifier_map where kind = 'MSISDN' and value = :'value'`, number), FOLLOWS).toBe(1)

  const opened = Math.ceil(Date.now() / 1000)
  network(number, 'open')
  network(number, 'update', '9')
  expect(network(number, 'release', '20')).toContain('HTTP 2 204')
  const seconds = String(Math.max(1, Math.floor(Date.now() / 1000) - opened))

  const desk = await (await browser.newContext()).newPage()
  await signInWithCode(desk, 'tomas.billing', `/console/customers/${customer.id}?tab=usage`)
  const usage = desk.getByRole('table', { name: 'Usage' })
  const roaming = usage.getByRole('row').filter({ hasText: 'Roaming data' })
  await expect(usage.getByRole('row').filter({ hasText: 'Home data' })).toHaveCount(2)

  const start = new Date(opened * 1000).toISOString().replace('.000', '')
  const record = { identifierKind: 'MSISDN', identifier: number, start, seconds, network: '00101', part: '1', last: 'F' }
  const sent = await call<{ items: { result: string }[] }>(desk, 'POST', '/api/mediation/v1/usage-events', {
    data: {
      source: 'LK-PGW-01',
      records: [
        { ...record, recordId: `live-${number.slice(1)}-${start}`, ratingGroup: '10', downlink: String(29 * MIB), chargingId: chargingIdOf(number) },
        { ...record, recordId: `file-${number.slice(1)}-${start}`, ratingGroup: '20', downlink: String(MIB), chargingId: `ch-${number}` },
      ],
    },
  })
  expect(sent.items.map(({ result }) => result)).toEqual(['ACCEPTED', 'ACCEPTED'])
  await expect.poll(() => count('charging', `select count(*) from record_outcome o join usage_match m on m.id = o.match_id join charged_subscription s on s.id = m.subscription_id where s.account_id = :'value'`, account), FOLLOWS).toBe(2)

  await desk.reload()
  await expect(roaming).toHaveCount(1)
  await expect(roaming).toContainText('0.022')
  await expect(usage.getByRole('row').filter({ hasText: 'Home data' })).toHaveCount(2)
  await roaming.click()
  const why = desk.getByRole('dialog')
  await expect(why).toContainText('Came in a usage file')
  await expect(why).toContainText('1 MiB on the bill')
  expect(await seriousFindings(desk)).toEqual([])

  await desk.goto(`/console/customers/${customer.id}?tab=usage`)
  await desk.getByRole('link', { name: 'Rate again' }).click()
  await desk.getByRole('combobox', { name: 'Take the price from the offer' }).fill('LK-POST-20')
  await choose(desk, 'Take the price from the offer', 'LK-POST-20, Field 20')
  await choose(desk, 'Its version', 'Field 20, version 1')
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date(start))
  await desk.getByLabel('First day of use').fill(today)
  await desk.getByLabel('Last day of use').fill(today)
  const reason = `Test of prices ${number}`
  await desk.getByLabel('Reason').fill(reason)
  expect(await seriousFindings(desk)).toEqual([])
  await desk.getByRole('button', { name: 'Compare' }).click()
  const job = desk.getByRole('dialog')
  await expect(job).toContainText('You planned this yourself', FOLLOWS)
  await expect(job).toContainText('Charges3')

  const finance = await (await browser.newContext()).newPage()
  await signInWithCode(finance, 'greta.finance', '/console/charging/rerating')
  const line = finance.getByRole('row').filter({ hasText: reason })
  await line.click()
  await finance.getByRole('dialog').getByRole('button', { name: 'Approve' }).click()
  await confirm(finance, 'Approve')
  await expect(line).toContainText('Done', FOLLOWS)
  expect(await seriousFindings(finance)).toEqual([])
  expect(count('charging', `select count(*) from charge where rating_version = 2 and source <> 'REVERSAL' and account_id = :'value'`, account)).toBe(3)
  expect(count('charging', `select sum(net) from charge where account_id = :'value'`, account)).toBe(0.022)

  await desk.goto(`/console/customers/${customer.id}?tab=usage`)
  await roaming.filter({ hasText: 'Rated again' }).click()
  await why.getByRole('button', { name: 'Take back' }).click()
  await confirm(desk, 'Take back', 'The customer was at home')
  await expect(roaming.filter({ hasText: 'Takes a charge back' })).toHaveCount(2, FOLLOWS)
  await expect(roaming.filter({ hasText: 'Taken back later' })).toHaveCount(2)
  expect(count('charging', `select sum(net) from charge where account_id = :'value'`, account)).toBe(0)
  expect(count('charging', `select count(*) from verify_buckets() v join bucket b on b.id = v.bucket_id where b.account_id = :'value'`, account)).toBe(0)

  await page.goto(`/console/customers/${customer.id}?tab=usage`)
  await expect(page.getByRole('table', { name: 'Usage' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Rate again' })).toHaveCount(0)
})
