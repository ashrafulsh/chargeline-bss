import { usePerson } from '../session/person'
import { Fault, useFormats } from '../ui'
import { useBalances } from './useBalances'

export function Wallet({ account, now }: { account: string; now: string | undefined }) {
  const mayRead = usePerson().permissions.includes('balance.read')
  const { price } = useFormats()
  const { data } = useBalances(account, { enabled: mayRead })
  const wallet = data?.buckets.find(({ kind }) => kind === 'WALLET')
  if (!mayRead || !data) return null
  const free = wallet?.free ?? '0'
  const missing = now === undefined ? 0 : Number(now) - Number(free)
  return (
    <div role="note" aria-label="Wallet" className="cl-state">
      <p>
        The wallet of this account has <strong className="cl-figures">{price(free, data.currency)}</strong>. The order is paid from it.
      </p>
      {missing > 0 ? (
        <Fault>That is too little for the price now. An item with a one-time price will fail, and a new line starts without its allowances until money is added.</Fault>
      ) : null}
    </div>
  )
}
