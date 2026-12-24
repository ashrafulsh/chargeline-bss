import type { ReactNode } from 'react'
import { Link } from 'react-router'
import type { CustomerSegment, OrderItem, OrderMoney, OrderPrice } from '../generated/commerce'
import { usePerson } from '../session/person'
import { Amount, useFormats } from '../ui'
import { aboutOf, titleOf } from './words'

const ONE_DAY = 86_400_000
const DAY = 10

interface ItemTableProps {
  items: OrderItem[]
  price: OrderPrice | undefined
  currency: string
  segment: CustomerSegment
  children?: (place: number) => ReactNode
}

const dayBefore = (day: string) => new Date(Date.parse(day) - ONE_DAY).toISOString().slice(0, DAY)

function Total({ label, now, monthly, currency }: { label: string; now: string; monthly: string; currency: string }) {
  return (
    <tr>
      <th scope="row">{label}</th>
      <td>
        <Amount amount={now} currency={currency} />
      </td>
      <td>
        <Amount amount={monthly} currency={currency} />
      </td>
    </tr>
  )
}

export function ItemTable({ items, price, currency, segment, children }: ItemTableProps) {
  const { day } = useFormats()
  const mayOpenLines = usePerson().permissions.includes('customer.read')
  const shown = ({ net, gross }: OrderMoney) => (segment === 'CONSUMER' ? gross : net)
  const rows = new Map(price?.rows.map((row) => [row.itemId, row]))
  return (
    <table className="cl-bill" aria-label="Items">
      <thead>
        <tr>
          <th scope="col">Item</th>
          <th scope="col">{price ? 'Now' : ''}</th>
          <th scope="col">{price ? 'Each month' : ''}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((item, place) => {
          const row = rows.get(item.id)
          const about = aboutOf(item)
          return (
            <tr key={item.id}>
              <td>
                <div className="cl-bill-item">
                  <span className="cl-bill-title">
                    {place + 1}. {titleOf(item)}
                  </span>
                  <span className="cl-muted cl-figures">
                    {item.subscriptionId && mayOpenLines ? <Link to={`/console/subscriptions/${item.subscriptionId}`}>{about}</Link> : about}
                  </span>
                  {row ? (
                    <span className="cl-muted">{row.until ? `Now is for ${day(row.from)} to ${day(dayBefore(row.until))}` : `Starts on ${day(row.from)}`}</span>
                  ) : null}
                  {children?.(place)}
                </div>
              </td>
              <td>{row ? <Amount amount={shown(row.now)} currency={currency} /> : null}</td>
              <td>{row ? <Amount amount={shown(row.monthly)} currency={currency} /> : null}</td>
            </tr>
          )
        })}
      </tbody>
      {price ? (
        <tfoot>
          {segment === 'CONSUMER' ? null : <Total label="Total before tax" now={price.now.net} monthly={price.monthly.net} currency={currency} />}
          <Total label="Total with tax" now={price.now.gross} monthly={price.monthly.gross} currency={currency} />
        </tfoot>
      ) : null}
    </table>
  )
}
