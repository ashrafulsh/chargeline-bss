import { useFormats } from './formats'
import type { Tone } from './StatusTag'

export interface Part {
  word: string
  count: number
  tone: Exclude<Tone, 'waiting'>
}

const WHOLE = 100

export function CountBar({ parts, of }: { parts: Part[]; of?: number | undefined }) {
  const { count } = useFormats()
  const seen = parts.filter((part) => part.count > 0)
  const whole = Math.max(
    of ?? 0,
    seen.reduce((sum, part) => sum + part.count, 0),
  )
  if (whole === 0) return '–'
  return (
    <div className="cl-counts">
      <div className="cl-count-bar" aria-hidden>
        {seen.map(({ word, count: some, tone }) => (
          <span key={word} className={`cl-${tone}`} style={{ width: `${String((some / whole) * WHOLE)}%` }} />
        ))}
      </div>
      <span className="cl-figures">{seen.map(({ word, count: some }) => `${count(some)} ${word}`).join(', ') || `0 of ${count(whole)}`}</span>
    </div>
  )
}
