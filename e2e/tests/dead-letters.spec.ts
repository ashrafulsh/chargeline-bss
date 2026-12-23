import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { count } from './database.ts'
import { signIn, signInWithCode } from './staff.ts'

const PAGE = '/console/ops/dead-letters'
const OPS = '/api/commerce/v1/ops'
const MORE_THAN_ITS_READER_TRIES = 4
const SENT = "select count(*) from outbox_event where event_id = :'value' and published_at is not null"
const HANDLED = "select count(*) from inbox_message where message_id = :'value'"

test('a message that was refused is shown, handled again and has one effect', async ({ page, context }) => {
  test.slow()
  const errors: string[] = []
  await signInWithCode(page, 'ops.admin', PAGE)
  await expect(page.getByRole('heading', { level: 1, name: 'Dead letters' })).toBeVisible()
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  const proof = (await context.cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''

  const letters = await Promise.all(
    ['kafka', 'rabbit'].map(async (destination) => {
      const label = `<img src=x onerror="document.title='broken'"> ${randomUUID()}`
      const answer = await page.request.post(`${OPS}/probes`, {
        headers: { 'X-XSRF-TOKEN': proof },
        data: { destination, label, failures: MORE_THAN_ITS_READER_TRIES },
      })
      expect(answer.status()).toBe(202)
      return { destination, label, id: ((await answer.json()) as { id: string }).id }
    }),
  )

  for (const { destination, label, id } of letters) {
    await expect(async () => {
      expect(await (await page.request.get(`${OPS}/dead-letters?source=${destination}&limit=100`)).text()).toContain(id)
    }).toPass({ intervals: [2000], timeout: 40_000 })
    expect(count('commerce', SENT, id)).toBe(1)
    expect(count('commerce', HANDLED, id)).toBe(0)

    await page.goto(`${PAGE}?source=${destination}`)
    const row = page.locator(`tr[data-row-key$="${id}"]`)
    await expect(row).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
    await row.click()
    const drawer = page.getByRole('dialog')
    await expect(drawer.getByText(label.slice(-36))).toBeVisible()
    await expect(page).toHaveTitle('Chargeline')
    expect(await seriousFindings(page)).toEqual([])
    await drawer.getByRole('button', { name: 'Replay' }).click()
    const question = page.getByRole('dialog', { name: 'Replay: platform.probe' })
    await question.getByRole('textbox').fill('The reader is repaired')
    await question.getByRole('button', { name: 'Replay' }).click()

    await expect(row).toHaveCount(0)
    await expect(() => {
      expect(count('commerce', HANDLED, id)).toBe(1)
    }).toPass({ timeout: 15_000 })
  }
  expect(errors).toEqual([])
})

test('staff of an operator get neither the page nor an answer', async ({ page }) => {
  await signIn(page, 'nadia.agent', PAGE)
  await expect(page.getByText('You may not open this page')).toBeVisible()
  await expect(page.getByText('ops.deadletter')).toBeVisible()
  expect((await page.request.get(`${OPS}/dead-letters?source=kafka`)).status()).toBe(403)
})
