import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { seriousFindings } from './axe.ts'
import { signIn } from './staff.ts'

const CATALOG = '/api/commerce/v1'

interface Sellable {
  items: { code: string; monthlyPrice?: { net: string; gross: string } }[]
  next?: string
}

async function sellable(page: Page, code: string) {
  let after = ''
  do {
    const answer = await page.request.get(`${CATALOG}/sellable-offerings?channel=STAFF&segment=CONSUMER${after}`)
    expect(answer.status()).toBe(200)
    const { items, next } = (await answer.json()) as Sellable
    const found = items.find((offer) => offer.code === code)
    if (found) return found
    after = next ? `&after=${encodeURIComponent(next)}` : ''
  } while (after)
  return undefined
}

async function choose(page: Page, field: string, option: string) {
  await page.getByRole('combobox', { name: field, exact: true }).click()
  await page.locator('.ant-select-dropdown:visible').getByTitle(option, { exact: true }).click()
}

test('an offer is drafted, its wrong price is refused and repaired, and it goes on sale', async ({ page }) => {
  test.slow()
  const code = `E2E-${randomUUID().slice(0, 8).toUpperCase()}`
  await signIn(page, 'lena.catalog', '/console/catalog')
  await page.getByRole('link', { name: 'New offer' }).click()
  await page.getByLabel('Code').fill(code.toLowerCase())
  await page.getByLabel('Name').fill('Evening 9')
  await page.getByRole('radio', { name: /^Postpaid/ }).check()
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Create draft' }).click()

  await expect(page.getByRole('heading', { level: 1, name: 'Evening 9' })).toBeVisible()
  await page.getByRole('checkbox', { name: /^Staff/ }).uncheck()
  await page.getByRole('checkbox', { name: /^Consumers/ }).uncheck()
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByText('Draft saved.')).toBeVisible()
  await page.getByRole('button', { name: 'Publish' }).click()
  const question = page.getByRole('dialog', { name: 'Publish: Evening 9, version 1' })
  await expect(question.getByRole('listitem')).toHaveCount(4)
  await expect(question.getByRole('button', { name: 'Publish' })).toBeDisabled()
  expect(await seriousFindings(page)).toEqual([])
  await question.getByRole('button', { name: /^A month:/ }).click()
  await expect(page.getByRole('textbox', { name: 'A month' })).toBeFocused()

  await page.getByRole('textbox', { name: 'A month' }).fill('nine')
  await choose(page, 'Speed', 'Mobile, up to 50 Mbit/s')
  await page.getByRole('checkbox', { name: /^Staff/ }).check()
  await page.getByRole('checkbox', { name: /^Consumers/ }).check()
  await page.getByRole('combobox', { name: 'Tax category' }).first().click()
  await page.locator('.ant-select-dropdown:visible').getByTitle(/^DEMO-STD/).click()
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByText('Write a price with digits and a point, like 20.00.')).toBeVisible()
  await expect(page.getByRole('textbox', { name: 'A month' })).toBeFocused()

  await page.getByRole('textbox', { name: 'A month' }).fill('9.00')
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByText('Draft saved.')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(await sellable(page, code)).toBeUndefined()

  await page.getByRole('button', { name: 'Publish' }).click()
  await expect(question.getByText(/Every check passed/)).toBeVisible()
  await question.getByRole('button', { name: 'Publish' }).click()
  await expect(page.getByRole('button', { name: 'Stop selling' })).toBeVisible()
  await expect(page.getByText(/EUR.9\.00 net/)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  expect(await sellable(page, code)).toMatchObject({ monthlyPrice: { net: '9.00' } })

  await page.getByRole('button', { name: 'Stop selling' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Stop selling' }).click()
  await expect(page.getByRole('button', { name: 'Stop selling' })).toHaveCount(0)
  expect(await sellable(page, code)).toBeUndefined()
})

test('an agent reads an offer and is refused a change', async ({ page }) => {
  await signIn(page, 'nadia.agent', '/console/catalog')
  await expect(page.getByRole('link', { name: 'New offer' })).toHaveCount(0)
  await page.getByRole('link', { name: 'LK-POST-20' }).click()
  await expect(page.getByRole('region', { name: 'Allowances' })).toBeVisible()
  await expect(page.getByRole('main').getByRole('textbox')).toHaveCount(0)
  expect(await seriousFindings(page)).toEqual([])
  const id = new URL(page.url()).pathname.split('/').pop() ?? ''
  const offer = (await (await page.request.get(`${CATALOG}/offerings/${id}`)).json()) as { versions: { id: string }[] }
  const token = (await page.context().cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const answer = await page.request.post(`${CATALOG}/offering-versions/${offer.versions[0]?.id ?? ''}/retire`, {
    headers: { 'X-XSRF-TOKEN': token },
  })
  expect(answer.status()).toBe(403)
  expect(await answer.json()).toMatchObject({ permission: 'catalog.publish' })
})
