import { useId, useState } from 'react'
import type { Bucket } from '../generated/charging'
import { useFormats, When } from '../ui'
import { titleOf } from './words'

const WHOLE = 100

export function shareOf(part: string, whole: number) {
  return whole > 0 ? Math.min(WHOLE, Math.max(0, (Number(part) / whole) * WHOLE)) : 0
}

export function useAmounts(currency: string) {
  const { price, about } = useFormats()
  return (amount: string, unit: Bucket['unit']) => (unit === 'MONEY' ? price(amount, currency) : about(Number(amount), unit))
}

export function BalanceBar({ bucket, currency }: { bucket: Bucket; currency: string }) {
  const id = useId()
  const text = useAmounts(currency)
  const { kind, unit, granted, used, reserved, free, offer, line, subscriptionId, validFrom, validTo } = bucket
  const isOver = Number(free) < 0
  const usedShare = shareOf(used, Number(granted))
  const keptShare = Math.min(WHOLE - usedShare, shareOf(reserved, Number(granted)))
  const [now] = useState(Date.now)
  const begins = Date.parse(validFrom) > now
  return (
    <section aria-labelledby={id} className="cl-balance">
      <h3 id={id}>
        {titleOf(bucket)}
        {offer ? <span className="cl-muted">, {offer}</span> : null}
      </h3>
      <p className="cl-balance-free">
        <strong className="cl-figures">{isOver ? text(free.slice(1), unit) : text(free, unit)}</strong> {isOver ? 'over the limit' : `left of ${text(granted, unit)}${kind === 'WALLET' ? ' paid in so far' : ''}`}
      </p>
      <div className={isOver ? 'cl-balance-bar cl-balance-over' : 'cl-balance-bar'} aria-hidden>
        <span style={{ width: `${String(usedShare)}%` }} />
        <span style={{ width: `${String(keptShare)}%` }} />
      </div>
      <dl className="cl-balance-parts">
        <dt>Used</dt>
        <dd>{text(used, unit)}</dd>
        <dt>Kept for usage</dt>
        <dd>{text(reserved, unit)}</dd>
      </dl>
      <p className="cl-muted">
        {subscriptionId ? `Only for ${line ?? 'one line'}. ` : 'For all lines of the account. '}
        {begins ? (
          <>
            Begins <When at={validFrom} plain />.{' '}
          </>
        ) : null}
        {kind === 'WALLET' ? (
          'It has no end.'
        ) : (
          <>
            Ends <When at={validTo} plain />.
          </>
        )}
      </p>
    </section>
  )
}
