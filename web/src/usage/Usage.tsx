import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { oncePerContent } from '../api/request'
import {
  getListBalanceEntriesQueryKey,
  getListUsageQueryKey,
  getReadBalancesQueryKey,
  getReadCapsQueryKey,
  reverseCharge,
  useListUsage,
  type UsageCharge,
  type UsagePage,
  type UsagePart,
} from '../generated/charging'
import { usePerson } from '../session/person'
import { ConfirmAction, DataTable, FilterBar, LinkButton, useAddress, useFormats, When, type Column, type Filter } from '../ui'
import { groupName, measureOfGroup, SOURCES } from './words'

const FILTERS: Filter[] = [
  { type: 'date', name: 'from', label: 'First day' },
  { type: 'date', name: 'to', label: 'Last day' },
]

const isZero = (amount: string | undefined) => Number(amount ?? 0) === 0

function noteOf({ late, reverses, reversedBy, ratingVersion }: UsageCharge) {
  if (reverses) return 'Takes a charge back'
  if (reversedBy) return 'Taken back later'
  if (ratingVersion > 1) return late ? 'Rated again, late' : 'Rated again'
  return late ? 'Late, for an earlier period' : null
}

function Paid({ part, charge }: { part: UsagePart; charge: UsageCharge }) {
  const { about, price } = useFormats()
  const measure = measureOfGroup(charge.ratingGroup)
  const units = about(Number(part.units ?? 0), measure)
  const money = price(part.amount ?? '0', charge.currency)
  switch (part.kind) {
    case 'ALLOWANCE':
      return (
        <li>
          {units} from the allowance. It had {about(Number(part.before ?? 0), measure)} left, then {about(Number(part.after ?? 0), measure)}.
        </li>
      )
    case 'WALLET':
      return (
        <li>
          {units} from the wallet: {money} with tax.
        </li>
      )
    case 'BILL':
      return (
        <li>
          {units} on the bill: {money} without tax.
        </li>
      )
    case 'UNFUNDED':
      return <li>{units} not charged. It was past a cap, or no money was left.</li>
    case 'LIMIT':
      return (
        <li>
          Counted against a spending limit: {price(part.before ?? '0', charge.currency)} before, {price(part.after ?? '0', charge.currency)} after.
        </li>
      )
  }
}

function TakeBack({ charge }: { charge: UsageCharge }) {
  const client = useQueryClient()
  const { price } = useFormats()
  const [once] = useState(oncePerContent)
  return (
    <ConfirmAction
      askReason
      action="Take back"
      object={`${groupName(charge.ratingGroup)}, ${price(charge.net, charge.currency)}`}
      effect="The charge is cancelled by a second one. What it took from the allowance, the wallet and the spending limits is given back. This cannot be undone."
      onConfirm={async (reason) => {
        const wish = { reason }
        try {
          await reverseCharge(charge.id, wish, once(wish))
        } finally {
          for (const queryKey of [
            getListUsageQueryKey(),
            getReadBalancesQueryKey(charge.accountId),
            getListBalanceEntriesQueryKey(charge.accountId),
            getReadCapsQueryKey(charge.accountId),
          ]) {
            void client.invalidateQueries({ queryKey })
          }
        }
      }}
    />
  )
}

function Explained({ charge }: { charge: UsageCharge }) {
  const { about, price, day, count } = useFormats()
  const { permissions } = usePerson()
  const { explanation, currency, ratingGroup } = charge
  const measure = measureOfGroup(ratingGroup)
  const { onlineUnits, recordUnits, reason } = explanation
  const taxedLater = isZero(charge.tax) && !isZero(charge.net) && !isZero(explanation.taxRate)
  return (
    <>
      <ul>
        {explanation.parts.map((part, place) => (
          <Paid key={`${part.kind} ${String(place)}`} part={part} charge={charge} />
        ))}
      </ul>
      <dl className="cl-facts cl-facts-words">
        <dt>Used</dt>
        <dd>
          <When at={charge.from} /> to <When at={charge.at} />
        </dd>
        {charge.line ? (
          <>
            <dt>Line</dt>
            <dd>{charge.line}</dd>
          </>
        ) : null}
        <dt>How we know</dt>
        <dd>{SOURCES[charge.source]}</dd>
        <dt>Offer</dt>
        <dd>{explanation.offer}</dd>
        <dt>Price</dt>
        <dd>{price(explanation.price, currency)} for each step, without tax</dd>
        <dt>Without tax</dt>
        <dd>{price(charge.net, currency)}</dd>
        <dt>Tax</dt>
        <dd>
          {taxedLater ? 'Added on the invoice' : price(charge.tax, currency)} ({count(Number(explanation.taxRate) * 100)} %)
        </dd>
        {taxedLater ? null : (
          <>
            <dt>With tax</dt>
            <dd>{price(charge.gross, currency)}</dd>
          </>
        )}
        <dt>Period</dt>
        <dd>
          Begins {day(charge.periodStart)}
          {charge.late ? '. The usage arrived after that period was counted, so it goes on the next bill.' : ''}
        </dd>
        {onlineUnits !== undefined && recordUnits !== undefined ? (
          <>
            <dt>Session and file</dt>
            <dd>
              {about(onlineUnits, measure)} counted live, {about(recordUnits, measure)} in files
            </dd>
          </>
        ) : null}
        {reason ? (
          <>
            <dt>Reason</dt>
            <dd>{reason}</dd>
          </>
        ) : null}
      </dl>
      {permissions.includes('usage.correct') && !charge.reverses && !charge.reversedBy ? <TakeBack charge={charge} /> : null}
    </>
  )
}

export function Usage({ account: { id } }: { account: { id: string } }) {
  const { params } = useAddress()
  const { permissions } = usePerson()
  const { about, price } = useFormats()
  const given = (name: string) => {
    const value = params.get(name)
    return value ? { [name]: value } : {}
  }
  const { data, ...answer } = useListUsage<UsagePage, Error>({ accountId: id, ...given('from'), ...given('to'), ...given('after') })
  const columns: Column<UsageCharge>[] = [
    { name: 'at', title: 'Used until', type: 'time', value: ({ at }) => at },
    { name: 'service', title: 'Service', type: 'text', width: 150, value: ({ ratingGroup }) => groupName(ratingGroup) },
    { name: 'note', title: 'Note', type: 'text', width: 200, value: noteOf },
    { name: 'units', title: 'Amount', type: 'text', width: 120, value: ({ units, ratingGroup }) => about(Number(units), measureOfGroup(ratingGroup)) },
    {
      name: 'allowance',
      title: 'From the allowance',
      type: 'text',
      width: 160,
      value: ({ allowanceUnits, ratingGroup }) => (isZero(allowanceUnits) ? null : about(Number(allowanceUnits), measureOfGroup(ratingGroup))),
    },
    { name: 'net', title: 'Without tax', type: 'text', width: 140, value: ({ net, currency }) => price(net, currency) },
    { name: 'line', title: 'Line', type: 'text', width: 150, optional: true, value: ({ line }) => line },
  ]
  return (
    <>
      <div className="cl-form-end">
        <LinkButton to={`/console/accounts/${id}/sessions`}>See the sessions</LinkButton>
        {permissions.includes('usage.correct') ? <LinkButton to={`/console/charging/rerating/new?account=${id}`}>Rate again</LinkButton> : null}
      </div>
      <FilterBar filters={FILTERS} />
      <DataTable
        name="usage"
        label="Usage"
        answer={{ ...answer, data: data?.items }}
        columns={columns}
        rowId={({ id: charge }) => charge}
        next={data?.next}
        otherLists={['tab', 'account']}
        empty={{ title: 'Nothing was used yet', next: <p>Usage appears here when the network or a usage file reports it.</p> }}
        detail={{
          title: ({ ratingGroup, net, currency }) => `Why ${groupName(ratingGroup).toLowerCase()} costs ${price(net, currency)}`,
          body: (charge) => <Explained charge={charge} />,
        }}
      />
    </>
  )
}
