import { expect, test } from '@playwright/test'
import { signInWithCode } from './staff.ts'

const TOKEN = /eyJ[\w-]{10,}\.[\w-]{10,}/

test('the browser never gets a token', async ({ page, context }) => {
  test.slow()
  const bodies = new Map<string, string>()
  await page.route(/:21000\/(auth\/me|api\/)/, async (route) => {
    const response = await route.fetch()
    bodies.set(`${String(response.status())} ${new URL(response.url()).pathname}`, await response.text())
    await route.fulfill({ response })
  })
  const headers: Promise<{ name: string; value: string }[]>[] = []
  page.on('response', (response) => {
    if (response.url().startsWith('http://localhost:21000/')) headers.push(response.headersArray())
  })
  await signInWithCode(page, 'ops.admin')
  await page.getByRole('heading', { level: 1, name: 'Dead letters' }).waitFor()
  await page.waitForLoadState('networkidle')

  expect([...bodies.keys()]).toEqual(['401 /auth/me', '200 /auth/me', '200 /api/commerce/v1/ops/dead-letters'])
  expect(JSON.stringify([...bodies.values()])).not.toMatch(TOKEN)
  const sent = JSON.stringify(await Promise.all(headers))
  expect(sent).toContain('/auth/callback')
  expect(sent).not.toMatch(TOKEN)
  expect(await page.content()).not.toMatch(TOKEN)
  expect(await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }, document.cookie]))).not.toMatch(TOKEN)
  const cookies = await context.cookies('http://localhost:21000/')
  expect(JSON.stringify(cookies)).not.toMatch(TOKEN)
  expect(cookies.find(({ name }) => name === '__Host-cl-session')).toMatchObject({ httpOnly: true, secure: true, sameSite: 'Lax', path: '/' })
})
