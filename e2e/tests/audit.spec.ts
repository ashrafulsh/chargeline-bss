import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { seriousFindings } from './axe.ts'
import { signInWithCode } from './staff.ts'

const USERS = '/api/commerce/v1/users'

test('the auditor sees a rename with both names, exports it and checks the trail', { tag: '@full' }, async ({ page, context, browser }) => {
  test.setTimeout(240_000)
  const username = `audit.${randomUUID().slice(0, 8)}`
  await signInWithCode(page, 'admin.larkfield')
  const proof = (await context.cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const headers = { 'X-XSRF-TOKEN': proof }
  const created = await page.request.post(USERS, { headers, data: { username, firstName: 'Mina', lastName: 'Brook', roles: ['agent'] } })
  expect(created.status()).toBe(201)
  const { id } = (await created.json()) as { id: string }
  const version = (await page.request.get(`${USERS}/${id}`)).headers()['etag'] ?? ''
  const renamed = await page.request.patch(`${USERS}/${id}`, { headers: { ...headers, 'If-Match': version }, data: { firstName: 'Mina', lastName: 'Brooks' } })
  expect(renamed.status()).toBe(200)
  expect((await page.request.get('/api/insight/v1/audit')).status()).toBe(403)

  const auditor = await (await browser.newContext()).newPage()
  const errors: string[] = []
  await signInWithCode(auditor, 'ines.auditor')
  auditor.on('pageerror', (error) => errors.push(error.message))
  auditor.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await expect(auditor.getByRole('heading', { level: 1, name: 'Audit trail' })).toBeVisible()
  await expect(async () => {
    await auditor.goto(`/console/audit?subjectId=${username}`)
    await expect(auditor.getByRole('row', { name: /user\.change/ })).toBeVisible({ timeout: 2000 })
  }).toPass({ timeout: 30_000 })
  await expect(auditor.getByRole('row')).toHaveCount(3)
  expect(await seriousFindings(auditor)).toEqual([])

  await auditor.getByRole('row', { name: /user\.change/ }).click()
  const drawer = auditor.getByRole('dialog', { name: 'user.change' })
  await expect(drawer.getByRole('row', { name: 'lastName Brook Brooks' })).toBeVisible()
  await expect(drawer.getByText('admin.larkfield')).toBeVisible()
  expect(await seriousFindings(auditor)).toEqual([])
  await auditor.setViewportSize({ width: 390, height: 844 })
  expect(await auditor.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  await auditor.setViewportSize({ width: 1280, height: 720 })
  await auditor.keyboard.press('Escape')

  const saved = auditor.waitForEvent('download')
  await auditor.getByRole('button', { name: 'Export CSV' }).click()
  const table = readFileSync(await (await saved).path(), 'utf8')
  expect(table.trim().split('\r\n')).toHaveLength(3)
  expect(table).toContain('""lastName"":""Brook""')

  await auditor.getByRole('button', { name: 'Check the trail' }).click()
  await expect(auditor.getByRole('status', { name: 'Result of the check' })).toContainText(/commerce.*whole.*Entries 1 to \d+/, { timeout: 30_000 })
  expect(await seriousFindings(auditor)).toEqual([])
  expect(errors).toEqual([])
})
