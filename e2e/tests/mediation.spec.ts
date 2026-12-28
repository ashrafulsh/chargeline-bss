import { expect, test, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { seriousFindings } from './axe.ts'
import { count } from './database.ts'
import { signInWithCode } from './staff.ts'

const GENERATOR = fileURLToPath(new URL('../../load/usagegen', import.meta.url))
const FOLLOWS = { timeout: 15_000 }
const NOBODY = 'imsi-99970999'

const confirmation = (page: Page, action: string) => page.getByRole('dialog', { name: `${action}: ` })

async function confirm(page: Page, action: string) {
  await confirmation(page, action).getByRole('button', { name: action }).click()
}

async function usageFile() {
  let path = ''
  await expect(() => {
    path = execFileSync(GENERATOR, ['--file', '1000', '--dup', '30', '--unknown', '20'], { encoding: 'utf8' }).trim()
  }).toPass({ intervals: [5_000], timeout: 90_000 })
  const records = readFileSync(path, 'utf8')
    .split('\n')
    .filter((line) => line.startsWith('R|'))
    .map((line) => {
      const [, id = '', kind = '', identifier = '', , start = ''] = line.split('|')
      return { id, kind, identifier, start }
    })
    .toSorted((one, other) => one.start.localeCompare(other.start))
  return { path, records }
}

test('a file is counted to the last record, one record is repaired and one is given up by two people', async ({ page, browser }) => {
  test.setTimeout(240_000)
  const { path, records } = await usageFile()
  const unknown = records.filter(({ identifier }) => identifier.startsWith(NOBODY))
  const [first, last] = [unknown.at(0)?.id ?? '', unknown.at(-1)?.id ?? '']
  const owner = records.find(({ kind, identifier }) => kind === 'SUPI' && !identifier.startsWith(NOBODY))?.identifier ?? ''

  await signInWithCode(page, 'tomas.billing', '/console/mediation')
  await page.getByRole('button', { name: 'Upload file' }).click()
  await confirmation(page, 'Upload file').getByLabel('Usage file').setInputFiles(path)
  await confirm(page, 'Upload file')
  const bar = page.getByRole('region', { name: 'Records of the file' })
  await expect(bar).toContainText('950 accepted, 30 duplicate, 20 in suspense', FOLLOWS)
  expect(await seriousFindings(page)).toEqual([])
  const file = new URL(page.url()).searchParams.get('open') ?? ''

  await page.goto('/console/mediation?tab=suspense')
  await page.getByRole('row', { name: last }).click()
  const record = page.getByRole('dialog')
  await expect(record).toContainText(NOBODY)
  await record.getByRole('textbox', { name: 'Identifier of the line' }).fill(owner)
  expect(await seriousFindings(page)).toEqual([])
  await record.getByRole('button', { name: 'Repair and try again' }).click()
  await confirm(page, 'Repair and try again')
  await expect(page.getByRole('status').filter({ hasText: '1 accepted, 0 duplicate, 0 still in suspense.' })).toBeVisible()

  await page.goto(`/console/mediation?open=${file}`)
  await expect(bar).toContainText('951 accepted, 30 duplicate, 19 in suspense')
  expect(count('mediation', `select count(*) from usage_record where file_id = :'value'`, file)).toBe(951)
  expect(count('mediation', `select count(*) from suspense_record where file_id = :'value' and state = 'OPEN'`, file)).toBe(19)
  expect(count('mediation', `select count(*) from verify_files() where file_id = :'value'`, file)).toBe(0)

  const note = `Test traffic of ${last}`
  await page.goto('/console/mediation?tab=suspense')
  await page.getByRole('row', { name: first }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Ask to discard' }).click()
  await confirmation(page, 'Ask to discard').getByLabel('Reason').fill(note)
  await confirm(page, 'Ask to discard')
  await expect(page.getByRole('status').filter({ hasText: 'Asked to discard 1 record.' })).toBeVisible()

  const finance = await browser.newContext()
  const desk = await finance.newPage()
  await signInWithCode(desk, 'greta.finance', '/console/mediation/discards')
  await desk.getByRole('row').filter({ hasText: 'tomas.billing' }).first().click()
  const asked = desk.getByRole('dialog')
  await expect(asked).toContainText(note)
  await expect(asked).not.toContainText(NOBODY)
  expect(await seriousFindings(desk)).toEqual([])
  await asked.getByRole('button', { name: 'Approve' }).click()
  await confirm(desk, 'Approve')
  await expect(desk.getByRole('status').filter({ hasText: 'The records were discarded.' })).toBeVisible()
  await finance.close()

  expect(count('mediation', `select count(*) from suspense_record where file_id = :'value' and state = 'DISCARDED'`, file)).toBe(1)
  await page.goto(`/console/mediation?open=${file}`)
  await expect(bar).toContainText('951 accepted, 30 duplicate, 19 in suspense')
})
