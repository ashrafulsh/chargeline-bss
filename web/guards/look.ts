import { globSync, readFileSync } from 'node:fs'

const COLOURED = '[\\w-]*(?:color|background|border[\\w-]*|outline|fill|stroke|shadow)'
const SHADES = '(?:light|dark|medium|deep|pale|hot|dim|sky|royal|sea)*'
const NAMES =
  'aqua|beige|black|blue|brown|coral|crimson|cyan|fuchsia|gold|gr[ae]y|green|indigo|ivory|khaki|lime|magenta|maroon|navy|olive|orange|orchid|pink|plum|purple|red|salmon|sienna|silver|tan|teal|tomato|turquoise|violet|wheat|white|yellow'

const LOOK = [
  /#(?:[0-9a-f]{8}|[0-9a-f]{6}|[0-9a-f]{3,4})\b/i,
  /\b(?:rgba?|hsla?|oklch|oklab|hwb|lab|lch|color-mix)\(/i,
  /\bfont-?size['"]?\s*[:=]\s*\{?['"]?\d/i,
  /\bz-?index['"]?\s*[:=]\s*\{?['"]?-?\d/i,
  new RegExp(`\\b${COLOURED}['"]?\\s*[:=]\\s*\\{?['"\`]?[^;,'"\`]*\\b${SHADES}(?:${NAMES})\\b`, 'i'),
]

export function looksOutsideTheTheme(text: string) {
  return text.split('\n').flatMap((line, index) => (LOOK.some((look) => look.test(line)) ? [`${String(index + 1)}: ${line.trim()}`] : []))
}

export function findLooks(folder: string) {
  return globSync(`${folder}/**/*.{ts,tsx,css}`)
    .filter((file) => !file.endsWith('/ui/theme.ts') && !file.includes('/generated/'))
    .flatMap((file) => looksOutsideTheTheme(readFileSync(file, 'utf8')).map((line) => `${file}:${line}`))
}
