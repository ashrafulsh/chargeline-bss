import { expect, test } from 'vitest'
import { color, TEXT_ON_GROUND } from './theme'

const READABLE = 4.5

function brightness(hex: string) {
  const [red = 0, green = 0, blue = 0] = [1, 3, 5]
    .map((start) => parseInt(hex.slice(start, start + 2), 16) / 255)
    .map((part) => (part <= 0.04045 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4))
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue
}

function contrast(one: string, other: string) {
  const [dark = 0, light = 0] = [brightness(one), brightness(other)].sort((a, b) => a - b)
  return (light + 0.05) / (dark + 0.05)
}

test('the measure is right: a colour on itself has 1 to 1, and the grey of borders is too weak for text', () => {
  expect(contrast(color.surface, color.surface)).toBe(1)
  expect(contrast(color.surface, color.ink)).toBeGreaterThan(14)
  expect(contrast(color.edge, color.canvas)).toBeLessThan(READABLE)
})

test.each(TEXT_ON_GROUND)('%s on %s can be read', (text, ground) => {
  expect(contrast(color[text], color[ground])).toBeGreaterThanOrEqual(READABLE)
})

test('the border of a control stands out from its ground', () => {
  expect(contrast(color.edge, color.surface)).toBeGreaterThanOrEqual(3)
})
