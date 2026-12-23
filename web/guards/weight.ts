import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { gzipSync } from 'node:zlib'

interface Chunk {
  file: string
  name?: string
  isEntry?: boolean
  imports?: string[]
  dynamicImports?: string[]
}

type Manifest = Record<string, Chunk>

const KIB = 1024
const FRAME_LIMIT = 450
const ROUTE_LIMIT = 150
const CHARTS = 'charts'

function withImports(manifest: Manifest, key: string, found = new Set<string>()) {
  if (!found.has(key)) {
    found.add(key)
    manifest[key]?.imports?.forEach((next) => withImports(manifest, next, found))
  }
  return found
}

export function weigh(folder: string) {
  const manifest = JSON.parse(readFileSync(join(folder, '.vite/manifest.json'), 'utf8')) as Manifest
  const size = (key: string) => gzipSync(readFileSync(join(folder, manifest[key]?.file ?? key))).length / KIB
  const sum = (keys: string[]) => Math.round(keys.reduce((total, key) => total + size(key), 0))
  const isChart = (key: string) => manifest[key]?.name === CHARTS

  const entries = Object.keys(manifest).filter((key) => manifest[key]?.isEntry)
  const frame = new Set(entries.flatMap((key) => [...withImports(manifest, key)]))
  const routes = [...new Set(Object.values(manifest).flatMap((chunk) => chunk.dynamicImports ?? []))].filter((key) => !frame.has(key))

  const lines = [{ name: 'frame', size: sum([...frame]), limit: FRAME_LIMIT }]
  for (const route of routes) {
    const own = [...withImports(manifest, route)].filter((key) => !frame.has(key) && !isChart(key))
    lines.push({ name: route, size: sum(own), limit: ROUTE_LIMIT })
  }
  const faults = lines
    .filter((line) => line.size > line.limit)
    .map((line) => `${line.name} has ${String(line.size)} KiB, the limit is ${String(line.limit)}`)
  if ([...frame].some(isChart)) faults.push('the frame loads the chart library, load it with the route that draws')
  return { lines, faults }
}
