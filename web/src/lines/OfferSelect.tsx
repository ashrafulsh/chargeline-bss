import { useId } from 'react'
import { useListSellableOfferings, type CustomerSegment, type SellableOffering, type SellablePage } from '../generated/commerce'
import { Select, useFormats } from '../ui'

interface OfferSelectProps {
  segment: CustomerSegment
  isFitting: (offer: SellableOffering) => boolean
  value: string | undefined
  nothing: string
  showNeeds?: boolean
  onChange: (chosen: SellableOffering) => void
}

export function OfferSelect({ segment, isFitting, value, nothing, showNeeds = false, onChange }: OfferSelectProps) {
  const id = useId()
  const { price } = useFormats()
  const { data, error, isPending } = useListSellableOfferings<SellablePage, Error>({ channel: 'STAFF', segment, limit: 100 })
  const costOf = ({ monthlyPrice, oneTimePrice }: SellableOffering) => {
    const cost = monthlyPrice ?? oneTimePrice
    if (!cost) return ''
    return `, ${price(segment === 'CONSUMER' ? cost.gross : cost.net, data?.currency ?? 'EUR')}${monthlyPrice ? ' a month' : ' once'}`
  }
  const all = data?.items ?? []
  const offers = all.filter(isFitting)
  const chosen = offers.find(({ versionId }) => versionId === value)
  const needs = showNeeds ? (chosen?.terms.requiresCodes ?? []) : []
  return (
    <div className="cl-field">
      <label htmlFor={id}>Offer</label>
      <Select
        id={id}
        loading={isPending}
        placeholder="Choose an offer"
        value={chosen?.versionId ?? null}
        notFoundContent={isPending ? 'Reading the offers' : nothing}
        options={offers.map((offer) => ({ value: offer.versionId, label: `${offer.terms.name}${costOf(offer)}` }))}
        onChange={(versionId) => {
          const next = offers.find((offer) => offer.versionId === versionId)
          if (next) onChange(next)
        }}
      />
      {value && data && !chosen ? <span className="cl-warn">Its offer is not on sale any more. Choose another one.</span> : null}
      {needs.length > 0 ? (
        <span className="cl-muted">
          It needs {needs.map((code) => all.find((offer) => offer.code === code)?.terms.name ?? code).join(' or ')} on this account or in this order.
        </span>
      ) : null}
      {error ? <span className="cl-danger">The offers could not be read. {error.message}</span> : null}
    </div>
  )
}
