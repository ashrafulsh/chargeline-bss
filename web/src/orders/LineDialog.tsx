import { useId, useState } from 'react'
import type { LineAccount, OfferingKind, OrderItem, OrderItemWish } from '../generated/commerce'
import { OfferSelect } from '../lines/OfferSelect'
import { ConfirmAction, Input } from '../ui'
import { FreeSelect, NUMBERS, SIMS, type Choice } from './FreeSelect'

interface Wanted {
  offer?: { versionId: string; kind: OfferingKind }
  number?: Choice
  sim?: Choice
  access: string
}

function wantedOf(item: OrderItem | undefined): Wanted {
  return {
    access: item?.accessRef ?? '',
    ...(item?.offer ? { offer: { versionId: item.offer.offeringVersionId, kind: item.offer.kind } } : {}),
    ...(item?.numberId ? { number: { value: item.numberId, label: item.number ?? '' } } : {}),
    ...(item?.simId ? { sim: { value: item.simId, label: item.iccid ?? '' } } : {}),
  }
}

function wishOf({ offer, number, sim, access }: Wanted): OrderItemWish | undefined {
  if (!offer) return undefined
  const line = { action: 'ADD', offeringVersionId: offer.versionId } as const
  if (offer.kind === 'BROADBAND') return access.trim() ? { ...line, accessRef: access.trim() } : undefined
  return number && sim ? { ...line, numberId: number.value, simId: sim.value } : undefined
}

interface LineDialogProps {
  account: Pick<LineAccount, 'number' | 'kind' | 'segment'>
  item?: { place: number; row: OrderItem }
  disabled: boolean
  onSave: (wish: OrderItemWish) => Promise<unknown>
}

export function LineDialog({ account, item, disabled, onSave }: LineDialogProps) {
  const id = useId()
  const [changed, setChanged] = useState<Partial<Wanted>>({})
  const wanted = { ...wantedOf(item?.row), ...changed }
  const wish = wishOf(wanted)
  const change = (next: Partial<Wanted>) => {
    setChanged({ ...changed, ...next })
  }
  return (
    <ConfirmAction
      safe
      action={item ? 'Change' : 'Add a line'}
      {...(item ? { name: `Change item ${String(item.place + 1)}` } : {})}
      object={item ? `item ${String(item.place + 1)}` : account.number}
      keep="Not now"
      disabled={disabled}
      blocked={!wish}
      onClosed={() => {
        setChanged({})
      }}
      onConfirm={async () => {
        if (wish) await onSave(wish)
      }}
      effect={() => (
        <>
          <OfferSelect
            showNeeds
            segment={account.segment}
            value={wanted.offer?.versionId}
            nothing="No offer is on sale for this account"
            isFitting={({ kind }) => kind === account.kind || (kind === 'BROADBAND' && account.kind === 'POSTPAID')}
            onChange={({ versionId, kind }) => {
              change({ offer: { versionId, kind } })
            }}
          />
          {wanted.offer?.kind === 'BROADBAND' ? (
            <div className="cl-field">
              <label htmlFor={id}>Access</label>
              <Input
                id={id}
                autoComplete="off"
                spellCheck={false}
                maxLength={40}
                value={wanted.access}
                onChange={(event) => {
                  change({ access: event.target.value })
                }}
              />
              <span className="cl-muted">The name of the socket or fibre at the address, with letters, digits and hyphens.</span>
            </div>
          ) : (
            <>
              <FreeSelect
                stock={NUMBERS}
                value={wanted.number}
                onChange={(number) => {
                  change({ number })
                }}
              />
              <FreeSelect
                stock={SIMS}
                value={wanted.sim}
                onChange={(sim) => {
                  change({ sim })
                }}
              />
            </>
          )}
        </>
      )}
    />
  )
}
