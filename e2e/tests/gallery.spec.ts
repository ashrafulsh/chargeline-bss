import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'

const PARTS = ['worklist', 'table-states', 'wide-table', 'states', 'form', 'values', 'actions']
const WIDTHS = [1440, 1280, 768, 390]
const WHOLE = { fullPage: true, stylePath: `${import.meta.dirname}/whole-page.css` }
const PICTURED = [1440, 390]

let complaints: string[] = []

test.beforeEach(({ page, baseURL }) => {
  complaints = []
  page.on('console', (message) => {
    if (message.type() === 'error') complaints.push(message.text())
  })
  page.on('pageerror', (error) => complaints.push(error.message))
  page.on('request', (request) => {
    if (!request.url().startsWith(`${String(baseURL)}/`) && !request.url().startsWith('data:')) complaints.push(`foreign request ${request.url()}`)
  })
})

async function open(page: Page, part: string, width = 1440) {
  await page.setViewportSize({ width, height: 900 })
  await page.goto(`/dev/ui/${part}`)
  await page.getByRole('heading', { level: 1 }).waitFor()
  await page.evaluate(() => document.fonts.ready)
}

function sideways(page: Page) {
  return page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
}

function expected(part: string) {
  return part === 'states' ? [expect.stringContaining('This part stops on purpose.')] : []
}

for (const part of PARTS) {
  for (const width of WIDTHS) {
    test(`${part} at ${String(width)} px`, async ({ page }) => {
      await open(page, part, width)
      expect(await sideways(page)).toBe(0)
      expect(await seriousFindings(page)).toEqual([])
      expect(complaints).toEqual(expected(part))
      if (PICTURED.includes(width)) await expect(page).toHaveScreenshot(`${part}-${String(width)}.png`, WHOLE)
    })
  }
}

for (const width of PICTURED) {
  test(`open row at ${String(width)} px`, async ({ page }) => {
    await open(page, 'worklist?open=INV-2026-000103', width)
    await expect(page.getByRole('dialog')).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
    await expect(page).toHaveScreenshot(`open-row-${String(width)}.png`)
  })

  test(`refused form at ${String(width)} px`, async ({ page }) => {
    await open(page, 'form', width)
    const refused = page.getByRole('region', { name: 'Refused fields' })
    await refused.getByRole('button', { name: 'Save address' }).click()
    await expect(refused.getByLabel('Street and number')).toBeFocused()
    await expect(refused.getByText('Two fields need a change.')).toBeInViewport()
    const newer = page.getByRole('region', { name: 'Changed by somebody else' })
    await newer.getByRole('button', { name: 'Save address' }).click()
    await expect(newer.getByRole('button', { name: 'Load the newer version' })).toBeVisible()
    await page.getByRole('region', { name: 'Saved' }).getByRole('button', { name: 'Save address' }).click()
    await expect(page.getByText('Address saved.')).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
    await page.evaluate(() => {
      scrollTo(0, 0)
    })
    await expect(page).toHaveScreenshot(`refused-form-${String(width)}.png`, WHOLE)
  })

  test(`confirmation at ${String(width)} px`, async ({ page }) => {
    await open(page, 'actions', width)
    await page.getByRole('button', { name: 'Void bill' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByRole('textbox').fill('Sent to the wrong customer')
    await dialog.getByRole('button', { name: 'Void bill' }).click()
    await expect(dialog.getByRole('alert')).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
    await expect(page).toHaveScreenshot(`confirmation-${String(width)}.png`)
  })
}

test('the menu opens on a phone and Escape gives the focus back', async ({ page }) => {
  await open(page, 'values', 390)
  const button = page.getByRole('button', { name: 'Open the menu' })
  await button.press('Enter')
  await expect(page.getByRole('dialog').getByRole('link', { name: 'Worklist' })).toBeVisible()
  await expect(page).toHaveScreenshot('menu-390.png')
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toBeHidden()
  await expect(button).toBeFocused()
})

test('a row opens and closes with the keyboard and keeps the focus', async ({ page }) => {
  await open(page, 'worklist')
  const row = page.getByRole('row', { name: 'Kwame Mensah' })
  await row.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toBeHidden()
  await expect(row).toBeFocused()
})

test('a long amount and an unknown state stay inside their column', async ({ page }) => {
  await open(page, 'worklist')
  const cut = await page.locator('.ant-table-tbody td').evaluateAll((cells) => cells.filter((cell) => cell.scrollWidth > cell.clientWidth).map((cell) => cell.textContent))
  expect(cut).toEqual([])
})

test('a long list keeps its scrollbars in view', async ({ page }) => {
  await page.clock.install()
  await open(page, 'wide-table')
  await page.clock.runFor(10_000)
  await expect(page.locator('.ant-table-tbody-virtual-scrollbar-vertical')).toBeVisible()
  await expect(page.locator('.ant-table-tbody-virtual-scrollbar-horizontal')).toBeVisible()
})

test('digits have the same width', async ({ page }) => {
  await open(page, 'values')
  const [ones, eights] = await Promise.all(['EUR 1,111.11', 'EUR 8,888.88'].map((text) => page.getByText(text).evaluate((amount) => amount.getBoundingClientRect().width)))
  expect(ones).toBeGreaterThan(0)
  expect(ones).toBe(eights)
})

test('without its fonts the page keeps its layout', async ({ page }) => {
  const widths = () =>
    page.evaluate(() => {
      const { fontFamily } = getComputedStyle(document.body)
      const faces = [fontFamily, getComputedStyle(document.documentElement).getPropertyValue('--cl-condensed')]
      const fonts = faces.flatMap((face) => [`400 100px ${face}`, `600 100px ${face}`])
      return Promise.all(
        fonts.map(async (font) => {
          await document.fonts.load(font).catch(() => [])
          const sample = document.createElement('span')
          sample.style.cssText = `font:${font};position:absolute;white-space:nowrap`
          sample.textContent = 'Nordwind Logistics: EUR 1,204.10 overdue since 30 November, sent to the customer again'
          document.body.append(sample)
          const { width } = sample.getBoundingClientRect()
          sample.remove()
          return width
        }),
      )
    })
  const loaded = () => page.evaluate(() => [...document.fonts].filter(({ status, family }) => status === 'loaded' && family.includes('IBM Plex')).length)
  await open(page, 'wide-table')
  const own = await widths()
  expect(await loaded()).toBeGreaterThanOrEqual(4)
  await page.route('**/*.woff2', (route) => route.abort())
  await page.reload()
  await page.getByRole('heading', { level: 1 }).waitFor()
  const standIn = await widths()
  expect(await loaded()).toBe(0)
  expect(await sideways(page)).toBe(0)
  standIn.forEach((width, face) => {
    expect(Math.abs(width / (own[face] ?? 0) - 1), `face ${String(face)}`).toBeLessThan(0.02)
  })
})
