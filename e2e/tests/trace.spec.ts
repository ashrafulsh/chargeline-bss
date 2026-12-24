import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { signInWithCode } from './staff.ts'

const USERS = '/api/commerce/v1/users'
const TRACES = 'http://localhost:21017/api/datasources/proxy/uid/tempo/api/v2/traces/'

test('one change is one trace from the browser to the archive, without names', { tag: '@full' }, async ({ page, context, browser }) => {
  test.setTimeout(240_000)
  const username = `trace.${randomUUID().slice(0, 8)}`
  await signInWithCode(page, 'admin.larkfield')
  const proof = (await context.cookies()).find(({ name }) => name === '__Host-cl-csrf')?.value ?? ''
  const id = randomUUID().replaceAll('-', '')
  const headers = { 'X-XSRF-TOKEN': proof, traceparent: `00-${id}-00f067aa0ba902b7-01` }
  const created = await page.request.post(USERS, { headers, data: { username, firstName: 'Wilhelmina', lastName: 'Brookstone', roles: ['agent'] } })
  expect(created.status()).toBe(201)

  const auditor = await (await browser.newContext()).newPage()
  await signInWithCode(auditor, 'ines.auditor')
  await expect(async () => {
    await auditor.goto(`/console/audit?subjectId=${username}`)
    await auditor.getByRole('row', { name: /user\.create/ }).click({ timeout: 2000 })
  }).toPass({ timeout: 30_000 })
  const link = auditor.getByRole('dialog', { name: 'user.create' }).getByRole('link', { name: 'Open the trace' })
  expect(await link.getAttribute('href')).toContain(id)

  const login = Buffer.from(`admin:${readFileSync('../.local/secrets/grafana_admin', 'utf8').trim()}`).toString('base64')
  await expect(async () => {
    const answer = await page.request.get(TRACES + id, { headers: { authorization: `Basic ${login}`, accept: 'application/json' } })
    const trace = await answer.text()
    for (const part of ['"gateway"', '"commerce"', '"insight"', 'publish platform.audit.v1', 'process platform.audit.v1']) expect(trace).toContain(part)
    for (const secret of [username, 'Wilhelmina', 'Brookstone']) expect(trace).not.toContain(secret)
  }).toPass({ timeout: 60_000 })
})
