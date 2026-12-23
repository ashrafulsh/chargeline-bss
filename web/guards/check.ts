import { globSync, readFileSync } from 'node:fs'
import { weigh } from './weight.ts'

const folder = process.argv[2] ?? 'dist'
const { lines, faults } = weigh(folder)
for (const { name, size, limit } of lines) console.log(`${name}: ${String(size)} of ${String(limit)} KiB gzipped`)

const gallery = globSync(`${folder}/**/*.{js,html,css}`).filter((file) => /dev\/ui|gallery/i.test(readFileSync(file, 'utf8')))
faults.push(...gallery.map((file) => `${file} holds the gallery, which is for development only`))

for (const fault of faults) console.error(fault)
process.exitCode = faults.length > 0 ? 1 : 0
