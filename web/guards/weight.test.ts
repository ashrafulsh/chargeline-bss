import { randomBytes } from 'node:crypto'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { build } from 'vite'
import { afterEach, beforeEach, expect, test } from 'vitest'
import { parted } from '../vite.config'
import { weigh } from './weight'

let folder: string

beforeEach(() => {
  folder = mkdtempSync(join(tmpdir(), 'chargeline-weight-'))
  const library = join(folder, 'node_modules', 'echarts')
  mkdirSync(library, { recursive: true })
  writeFileSync(join(library, 'package.json'), '{"name":"echarts","version":"1.0.0","type":"module","main":"index.js"}')
  writeFileSync(join(library, 'index.js'), heavy(300))
  writeFileSync(join(folder, 'index.html'), '<script type="module" src="/main.js"></script>')
})

afterEach(() => {
  rmSync(folder, { recursive: true })
})

function heavy(kib: number) {
  return `export const draw = () => console.log('${randomBytes(kib * 1024).toString('base64')}')\n`
}

async function faultsOf(main: string, route: string) {
  writeFileSync(join(folder, 'main.js'), main)
  writeFileSync(join(folder, 'route.js'), route)
  await build({ configFile: false, root: folder, logLevel: 'silent', build: parted })
  return weigh(join(folder, 'dist')).faults
}

test('a chart library that the route loads is allowed', async () => {
  expect(await faultsOf("import('./route.js')", "import { draw } from 'echarts'\ndraw()")).toEqual([])
})

test('a chart library in the frame is refused', async () => {
  expect(await faultsOf("import { draw } from 'echarts'\ndraw()\nimport('./route.js')", 'console.log(1)')).toEqual([
    'the frame loads the chart library, load it with the route that draws',
  ])
})

test('a heavy route is refused', async () => {
  expect(await faultsOf("import('./route.js')", `${heavy(200)}draw()`)).toEqual([
    expect.stringMatching(/^route\.js has 2\d\d KiB, the limit is 150$/),
  ])
})
