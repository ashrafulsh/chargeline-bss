import { expect, test } from 'vitest'
import { findLooks, looksOutsideTheTheme } from './look'

test.each([
  'const box = { color: "#123456" }',
  'const box = { fontSize: 13 }',
  '.box { font-size: 13px }',
  '.box { color: rgb(1 2 3) }',
  '.box { z-index: 5 }',
  "const box = { background: 'white' }",
  "const box = { backgroundColor: 'red' }",
  "const box = { borderColor: 'white' }",
  "const box = { border: '1px solid red' }",
  "const box = { color: 'crimson' }",
  '.box { border: 1px solid black }',
  '<Box zIndex={5} />',
  '<Box fontSize={13} />',
  '<Box color="red" />',
])('%s is refused outside the theme file', (line) => {
  expect(looksOutsideTheTheme(line)).toEqual([`1: ${line}`])
})

test.each(['.box { color: var(--cl-ink); font-size: var(--cl-text-13) }', "document.getElementById('root')", '<a href="#content">', '.box { color: inherit; border: 1px solid transparent; background: none }', "const box = { border: '0 solid var(--cl-line)' }", 'const red = 1'])(
  '%s is allowed',
  (line) => {
    expect(looksOutsideTheTheme(line)).toEqual([])
  },
)

test('colours, sizes and layers exist only in the theme file', () => {
  expect(findLooks('src')).toEqual([])
})
