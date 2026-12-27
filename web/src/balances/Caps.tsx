import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { oncePerContent } from '../api/request'
import { getReadCapsQueryKey, liftCap, useReadCaps, type Cap, type CapPrice, type Caps as Found } from '../generated/charging'
import { usePerson } from '../session/person'
import { asFailure, ConfirmAction, StateView, useFormats, When } from '../ui'
import { groupName, measureOfGroup } from '../usage/words'
import { shareOf } from './BalanceBar'
import { CAP_WORDS, capName } from './words'

const EVERY_FIVE_SECONDS = 5_000

const millionths = (amount: string) => Math.round(Number(amount) * 1_000_000)

function Price({ of: { ratingGroup, stepUnits, net, gross }, currency }: { of: CapPrice; currency: string }) {
  const { price, about } = useFormats()
  return (
    <li>
      {groupName(ratingGroup)}: {price(net, currency)} for each {about(stepUnits, measureOfGroup(ratingGroup))}, {price(gross, currency)} with tax
    </li>
  )
}

function Lift({ account, cap, currency }: { account: string; cap: Cap; currency: string }) {
  const client = useQueryClient()
  const { price } = useFormats()
  const [once] = useState(oncePerContent)
  return (
    <ConfirmAction
      safe
      action="Lift the cap"
      object={capName(cap)}
      keep="Keep the cap"
      onConfirm={async () => {
        const wish = { textVersion: CAP_WORDS }
        try {
          client.setQueryData(getReadCapsQueryKey(account), await liftCap(account, cap.code, wish, once(wish)))
        } finally {
          void client.invalidateQueries({ queryKey: getReadCapsQueryKey(account) })
        }
      }}
      effect={() => (
        <>
          <p>
            Usage goes on past {price(cap.limit, currency)} and is charged at these prices, without an upper limit from this cap. A notice follows at{' '}
            {price(cap.extraNoticeAmount, currency)}.
          </p>
          <ul>
            {cap.prices.map((one) => (
              <Price key={`${String(one.ratingGroup)} ${one.net}`} of={one} currency={currency} />
            ))}
          </ul>
          <p>
            The lift ends with the period, <When at={cap.validTo} plain />. Then a new cap begins. It cannot be taken back before.
          </p>
          <p>Only go on when the customer has agreed to this.</p>
        </>
      )}
    />
  )
}

function OneCap({ account, cap, currency }: { account: string; cap: Cap; currency: string }) {
  const id = useId()
  const { price } = useFormats()
  const { permissions } = usePerson()
  const share = shareOf(cap.used, Number(cap.limit))
  const left = millionths(cap.limit) - millionths(cap.used)
  const isReached = left <= 0 || cap.prices.some(({ net }) => left < millionths(net))
  return (
    <section aria-labelledby={id} className="cl-balance">
      <h3 id={id}>{capName(cap)}</h3>
      <p className="cl-balance-free">
        <strong className="cl-figures">{price(cap.used, currency)}</strong> spent of {price(cap.limit, currency)}
      </p>
      <div className="cl-balance-bar" aria-hidden>
        <span style={{ width: `${String(share)}%` }} />
        <span style={{ width: `${String(Math.min(100 - share, shareOf(cap.reserved, Number(cap.limit))))}%` }} />
      </div>
      <p>
        {cap.liftedAt ? (
          <>
            Lifted on <When at={cap.liftedAt} plain />, usage goes on past the cap.
          </>
        ) : isReached ? (
          'Reached. This usage has stopped.'
        ) : (
          'Usage stops when the cap is reached.'
        )}
      </p>
      <p className="cl-muted">
        {cap.ratingGroups.map(groupName).join(', ')}, all lines of the account, without tax. {cap.liftedAt ? 'The lift ends' : 'Ends'}{' '}
        <When at={cap.validTo} plain />.
      </p>
      {!cap.liftedAt && permissions.includes('cap.lift') ? <Lift account={account} cap={cap} currency={currency} /> : null}
    </section>
  )
}

export function Caps({ account }: { account: string }) {
  const id = useId()
  const { data, error, refetch } = useReadCaps<Found, Error>(account, { query: { refetchInterval: EVERY_FIVE_SECONDS } })
  return (
    <section aria-labelledby={id} className="cl-movements">
      <h2 id={id}>Spending caps</h2>
      {data ? (
        data.caps.length > 0 ? (
          <div className="cl-balances">
            {data.caps.map((cap) => (
              <OneCap key={cap.code} account={account} cap={cap} currency={data.currency} />
            ))}
          </div>
        ) : (
          <StateView kind="empty" title="No spending cap yet">
            <p>A cap for roaming appears when the first line of the account works.</p>
          </StateView>
        )
      ) : error ? (
        <StateView kind="error" title="The spending caps could not be loaded" failure={asFailure(error)} onRetry={refetch} />
      ) : (
        <StateView kind="loading" label="Loading the spending caps" />
      )}
    </section>
  )
}
