import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { oncePerContent } from '../api/request'
import {
  getListBalanceChangesQueryKey,
  requestBalanceChange,
  type BalanceChangeReason,
  type Balances,
  type Bucket,
  type NewBalanceChange,
} from '../generated/charging'
import { ConfirmAction, Fault, Input, OneOf, QuantityInput, Select, useFormats } from '../ui'
import { useAmounts } from './BalanceBar'
import { inOrder, isChangedByHand, REASONS, titleOf } from './words'

const MONEY = /^\d{1,9}(\.\d{1,2})?$/
const LONGEST_NOTE = 500

interface Typed {
  bucket?: string
  way: 'ADD' | 'TAKE'
  units?: number | undefined
  money: string
  reason?: BalanceChangeReason
  note: string
}

const BLANK: Typed = { way: 'ADD', money: '', note: '' }

const nameOf = (bucket: Bucket) => [titleOf(bucket), bucket.offer, bucket.line].filter(Boolean).join(', ')

function amountOf({ way, units, money }: Typed, bucket: Bucket) {
  const size = bucket.unit === 'MONEY' ? (MONEY.test(money.trim()) ? money.trim() : '') : units && Number.isSafeInteger(units) ? String(units) : ''
  if (!size || Number(size) === 0) return undefined
  return way === 'TAKE' ? `-${size}` : size
}

function wishOf(typed: Typed, bucket: Bucket | undefined): NewBalanceChange | undefined {
  const amount = bucket ? amountOf(typed, bucket) : undefined
  const note = typed.note.trim()
  if (!bucket || !amount || !typed.reason || !note) return undefined
  return { bucketId: bucket.id, amount, reasonCode: typed.reason, note }
}

const isTooMuch = (wish: NewBalanceChange | undefined, bucket: Bucket | undefined) =>
  wish !== undefined && bucket !== undefined && Number(bucket.free) + Number(wish.amount) < 0

export function ChangeBalance({ balances, number, onAsked }: { balances: Balances; number: string; onAsked: () => void }) {
  const client = useQueryClient()
  const { price } = useFormats()
  const text = useAmounts(balances.currency)
  const [once, startAnew] = useState(oncePerContent)
  const [typed, setTyped] = useState(BLANK)
  const buckets = inOrder(balances.buckets).filter(isChangedByHand)
  const kept = buckets.find(({ id }) => id === typed.bucket)
  const isGone = typed.bucket !== undefined && !kept
  const bucket = kept ?? buckets[0]
  const wish = isGone ? undefined : wishOf(typed, bucket)
  const tooMuch = isTooMuch(wish, bucket)
  const change = (part: Partial<Typed>) => {
    setTyped((known) => ({ ...known, ...(bucket && known.bucket === undefined ? { bucket: bucket.id } : {}), ...part }))
  }
  if (!bucket) return null
  const { unit } = bucket
  return (
    <ConfirmAction
      safe
      action="Change balance"
      object={number}
      keep="Not now"
      blocked={!wish || tooMuch}
      onClosed={() => {
        setTyped(BLANK)
      }}
      onConfirm={async () => {
        if (!wish) return
        await requestBalanceChange(balances.accountId, wish, once(wish))
        startAnew(oncePerContent)
        void client.invalidateQueries({ queryKey: getListBalanceChangesQueryKey() })
        onAsked()
      }}
      effect={() => (
        <>
          <p>Nothing changes until another person has approved it.</p>
          <div className="cl-field">
            <label htmlFor="balance">Balance</label>
            <Select
              id="balance"
              value={isGone ? null : bucket.id}
              options={buckets.map((one) => ({ value: one.id, label: nameOf(one) }))}
              onChange={(chosen) => {
                if (chosen) change({ bucket: chosen, units: undefined, money: '' })
              }}
            />
            {isGone ? <Fault>This balance has ended in the meantime. Choose another one.</Fault> : <p className="cl-muted">Now {text(bucket.free, unit)} are left.</p>}
          </div>
          <div className="cl-field">
            <OneOf
              label="What to do"
              value={typed.way}
              onChange={(way) => {
                change({ way: way as Typed['way'] })
              }}
              choices={[
                { value: 'ADD', label: 'Add', text: 'The customer gets more.' },
                { value: 'TAKE', label: 'Take away', text: 'Never more than what is left.' },
              ]}
            />
          </div>
          <div className="cl-field">
            <label htmlFor="change-amount">Amount</label>
            {unit === 'MONEY' ? (
              <Input
                id="change-amount"
                inputMode="decimal"
                suffix={balances.currency}
                value={typed.money}
                onChange={(event) => {
                  change({ money: event.target.value })
                }}
              />
            ) : (
              <QuantityInput
                key={bucket.id}
                id="change-amount"
                label="Amount"
                measure={unit}
                value={typed.units ?? null}
                onChange={(units) => {
                  change({ units })
                }}
              />
            )}
            {tooMuch ? <Fault>Only {unit === 'MONEY' ? price(bucket.free, balances.currency) : text(bucket.free, unit)} can be taken away.</Fault> : null}
          </div>
          <div className="cl-field">
            <label htmlFor="change-reason">Reason</label>
            <Select
              id="change-reason"
              value={typed.reason ?? null}
              placeholder="Choose a reason"
              options={Object.entries(REASONS).map(([value, label]) => ({ value: value as BalanceChangeReason, label }))}
              onChange={(reason) => {
                if (reason) change({ reason })
              }}
            />
          </div>
          <div className="cl-field">
            <label htmlFor="change-note">Note for the person who approves</label>
            <Input.TextArea
              id="change-note"
              rows={2}
              maxLength={LONGEST_NOTE}
              value={typed.note}
              onChange={(event) => {
                change({ note: event.target.value })
              }}
            />
          </div>
        </>
      )}
    />
  )
}
