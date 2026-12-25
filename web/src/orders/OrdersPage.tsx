import { useListOrders, type ListOrdersParams, type OrderEntry, type OrderPage } from '../generated/commerce'
import { wordsOf } from '../lines/words'
import { DataTable, FilterBar, PageHeader, useAddress, useFormats, type Column, type Filter } from '../ui'
import { nameOf, ORDER_STATES } from './words'

const FILTERS: Filter[] = [{ type: 'choice', name: 'state', label: 'State', options: wordsOf(ORDER_STATES) }]

function columnsFor(count: (value: number) => string): Column<OrderEntry>[] {
  return [
    { name: 'number', title: 'Order', type: 'text', width: 130, value: nameOf, to: ({ id }) => `/console/orders/${id}` },
    { name: 'customer', title: 'Customer', type: 'text', value: ({ customer }) => customer },
    { name: 'account', title: 'Account', type: 'text', width: 120, value: ({ account }) => account },
    { name: 'state', title: 'State', type: 'state', width: 170, value: ({ state }) => state, states: ORDER_STATES },
    { name: 'size', title: 'Items', type: 'text', width: 80, value: ({ size }) => count(size) },
    {
      name: 'monthly',
      title: 'Each month',
      type: 'amount',
      value: ({ monthly, currency }) => (monthly === undefined ? null : { amount: monthly, currency }),
    },
    { name: 'at', title: 'Sent or begun', type: 'time', value: ({ submittedAt, createdAt }) => submittedAt ?? createdAt },
  ]
}

export function OrdersPage() {
  const { params } = useAddress()
  const { count } = useFormats()
  const [state, after] = [params.get('state'), params.get('after')]
  const wanted = { ...(state === null ? {} : { state }), ...(after === null ? {} : { after }) } as ListOrdersParams
  const { data, ...answer } = useListOrders<OrderPage, Error>(wanted)
  return (
    <>
      <PageHeader title="Orders" />
      <FilterBar filters={FILTERS} />
      <DataTable
        name="orders"
        label="Orders"
        answer={{ ...answer, data: data?.items }}
        columns={columnsFor(count)}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'No order yet', next: <p>An order begins on the account of a customer.</p> }}
      />
    </>
  )
}
