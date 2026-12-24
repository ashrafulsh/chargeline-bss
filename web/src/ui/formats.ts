import { quantityText, type Measure } from './QuantityInput'
import { useSettings } from './settings'

const MOST_DIGITS = 6

export function useFormats() {
  const { locale, zone } = useSettings()
  const count = (value: number) => new Intl.NumberFormat(locale).format(value)
  return {
    count,
    quantity: (units: number, measure: Measure) => quantityText(units, measure, count),
    price: (amount: string, currency: string) =>
      new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay: 'code', maximumFractionDigits: MOST_DIGITS }).format(
        amount as Intl.StringNumericLiteral,
      ),
    day: (date: string) => new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(new Date(date)),
    moment: (at: string) => new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short', timeZone: zone }).format(new Date(at)),
  }
}
