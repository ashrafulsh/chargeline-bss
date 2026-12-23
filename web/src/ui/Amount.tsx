import { useSettings } from './settings'

export interface Money {
  amount: string
  currency: string
}

export function Amount({ amount, currency }: Money) {
  const { locale } = useSettings()
  let shown = `${currency} ${amount}`
  if (/^-?\d+(\.\d+)?$/.test(amount) && /^[A-Z]{3}$/.test(currency)) {
    const options: Intl.NumberFormatOptions = { style: 'currency', currency, currencyDisplay: 'code', signDisplay: 'negative' }
    shown = new Intl.NumberFormat(locale, options).format(amount as Intl.StringNumericLiteral)
  }
  return <span className="cl-figures cl-amount">{shown}</span>
}
