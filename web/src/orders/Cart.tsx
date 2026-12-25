import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { ifStill, oncePerContent, onlyOnce, RequestFailed } from '../api/request'
import {
  createOrder,
  getReadOrderQueryKey,
  previewOrder,
  readOrder,
  replaceOrderItems,
  submitOrder,
  type LineAccount,
  type Order,
  type OrderItem,
  type OrderItemWish,
  type OrderPrice,
} from '../generated/commerce'
import { Wallet } from '../balances/Wallet'
import { usePerson } from '../session/person'
import { Amount, asFailure, Button, Fault, Flex, StateView, type FieldFault } from '../ui'
import { ItemTable } from './ItemTable'
import { LineDialog } from './LineDialog'
import { FREE_STOCK, wishOf } from './words'

const COMMERCE = '/api/commerce/v1/'
const UNCHANGED = 'The order was not changed'
const LOST = { title: 'Another order took what these items had', message: 'The rest is saved. Choose again for them.' }
const CHANGED = 412
const PLACE = /^\/items\/(\d+)\//
const TAKEN = ['number.not-available', 'sim.not-available']

interface Placed extends FieldFault {
  item: string | undefined
}

interface Refusal {
  title: string
  message: string
  faults: Placed[]
  numbers?: { id: string; number: string }[]
  before?: OrderPrice | undefined
  inTheWay?: string | undefined
}

const placeOf = ({ pointer }: FieldFault) => Number(PLACE.exec(pointer)?.[1] ?? -1)

const placed = (faults: FieldFault[], items: OrderItem[]) => faults.map((fault) => ({ ...fault, item: items[placeOf(fault)]?.id }))

function refusalOf(title: string, thrown: unknown, sent: OrderItem[]): Refusal {
  const { message, faults = [] } = asFailure(thrown)
  const { numbers, shown, orderId } = thrown instanceof RequestFailed ? thrown : {}
  return { title, message, faults: placed(faults, sent), numbers: numbers ?? [], before: shown, inTheWay: orderId }
}

function without(wishes: OrderItemWish[], taken: FieldFault[]) {
  const lost = new Set(taken.map(({ pointer }) => pointer))
  return wishes.map(({ numberId, simId, ...wish }, place) => ({
    ...wish,
    ...(numberId && !lost.has(`/items/${String(place)}/numberId`) ? { numberId } : {}),
    ...(simId && !lost.has(`/items/${String(place)}/simId`) ? { simId } : {}),
  }))
}

export function usePutOrder() {
  const client = useQueryClient()
  return async (order: Order) => {
    const key = getReadOrderQueryKey(order.id)
    await client.cancelQueries({ queryKey: key })
    client.setQueryData<Order>(key, (known) => (known && Number(known.version) > Number(order.version) ? known : order))
    void client.invalidateQueries({ predicate: ({ queryKey: [address] }) => String(address).startsWith(COMMERCE) && address !== key[0] })
  }
}

interface CartProps {
  order?: Order
  account: Pick<LineAccount, 'id' | 'number' | 'kind' | 'segment'>
  onSubmitted?: (order: Order) => void
}

export function Cart({ order, account, onSubmitted }: CartProps) {
  const client = useQueryClient()
  const put = usePutOrder()
  const navigate = useNavigate()
  const mayOrder = usePerson().permissions.includes('order.create')
  const [once] = useState(oncePerContent)
  const [busy, setBusy] = useState(false)
  const [refusal, setRefusal] = useState<Refusal>()
  const part = useRef<HTMLElement>(null)
  const isHandingOver = useRef(false)
  const items = order?.items ?? []
  const wishes = items.map(wishOf)
  const needsPrice = mayOrder && items.length > 0 && !order?.price

  const {
    error: noPrice,
    isFetching: isPricing,
    refetch,
  } = useQuery({
    queryKey: ['price of an order', order?.id, order?.version],
    queryFn: async () => {
      const priced = await previewOrder(order?.id ?? '', onlyOnce())
      await put(priced)
      return priced.version
    },
    enabled: needsPrice,
    staleTime: Infinity,
  })

  const isWorking = busy || isPricing

  function refresh() {
    if (order) void client.invalidateQueries({ queryKey: getReadOrderQueryKey(order.id) })
    void client.invalidateQueries({ predicate: ({ queryKey: [, what] }) => what === FREE_STOCK })
  }

  async function changed(draft: Order, wanted: OrderItemWish[]) {
    try {
      return await replaceOrderItems(draft.id, { items: wanted }, ifStill(draft.version))
    } catch (thrown) {
      if (order || asFailure(thrown).status !== CHANGED) throw thrown
      return replaceOrderItems(draft.id, { items: wanted }, ifStill((await readOrder(draft.id)).version))
    }
  }

  async function save(wanted: OrderItemWish[], own?: number) {
    try {
      const draft = order ?? (await createOrder({ accountId: account.id }, once({ accountId: account.id })))
      let taken: FieldFault[] = []
      const saved = await changed(draft, wanted).catch((thrown: unknown) => {
        taken = asFailure(thrown).faults ?? []
        if (taken.length === 0 || taken.some((fault) => !TAKEN.includes(fault.code ?? '') || placeOf(fault) === own)) throw thrown
        return changed(draft, without(wanted, taken))
      })
      setRefusal(taken.length > 0 ? { ...LOST, faults: placed(taken, saved.items) } : undefined)
      await put(saved)
      if (!order) await navigate(`/console/orders/${saved.id}`, { replace: true })
    } catch (thrown) {
      refresh()
      throw thrown
    }
  }

  async function run(title: string, work: () => Promise<unknown>, sent = items) {
    if (busy) return
    setBusy(true)
    try {
      await work()
      part.current?.focus()
    } catch (thrown) {
      setRefusal(refusalOf(title, thrown, sent))
      if (order && thrown instanceof RequestFailed && thrown.shown) await previewOrder(order.id, onlyOnce()).then(put, refresh)
      else refresh()
    } finally {
      setBusy(false)
    }
  }

  async function replacedInDialog(place: number, wanted: OrderItemWish) {
    isHandingOver.current = true
    await save(replaced(place, wanted), place).catch((thrown: unknown) => {
      isHandingOver.current = false
      throw thrown
    })
  }

  useEffect(() => {
    if (isHandingOver.current) part.current?.focus()
    isHandingOver.current = false
  }, [order?.version])

  async function submit() {
    if (!order) return
    const sent = await submitOrder(order.id, undefined, { headers: { ...ifStill(order.version).headers, ...once({ submit: order.version }).headers } })
    await put(sent)
    onSubmitted?.(sent)
  }

  const replaced = (place: number, wish: OrderItemWish) => wishes.map((known, at) => (at === place ? wish : known))
  const elsewhere = (refusal?.faults ?? []).filter(({ item }) => !items.some(({ id }) => id === item))

  function beside(place: number) {
    const item = items[place]
    const wish = wishes[place]
    const faults = (refusal?.faults ?? []).filter((fault) => fault.item === item?.id)
    const noNumber = faults.some(({ pointer }) => pointer.endsWith('/numberId'))
    return (
      <>
        {faults.map(({ pointer, detail }) => (
          <Fault key={`${pointer} ${detail}`}>{detail}</Fault>
        ))}
        {noNumber && wish ? (
          <Flex wrap gap="small">
            {refusal?.numbers?.map(({ id, number }) => (
              <Button key={id} disabled={isWorking} onClick={() => void run(UNCHANGED, () => save(replaced(place, { ...wish, numberId: id }), place))}>
                Take {number}
              </Button>
            ))}
          </Flex>
        ) : null}
        {mayOrder && item ? (
          <Flex gap="small">
            {item.action === 'ADD' && !item.subscriptionId ? (
              <LineDialog account={account} item={{ place, row: item }} disabled={isWorking} onSave={(wanted) => replacedInDialog(place, wanted)} />
            ) : null}
            <Button
              aria-label={`Remove item ${String(place + 1)}`}
              disabled={isWorking}
              onClick={() =>
                void run(
                  UNCHANGED,
                  () => save(wishes.filter((_, at) => at !== place)),
                  items.filter((_, at) => at !== place),
                )
              }
            >
              Remove
            </Button>
          </Flex>
        ) : null}
      </>
    )
  }

  return (
    <section ref={part} tabIndex={-1} aria-label="Order" className="cl-hand-over">
      {refusal ? (
        <div role="alert" className="cl-form-failure">
          <p className="cl-state-title">
            <Fault>{refusal.title}</Fault>
          </p>
          <p>{refusal.message}</p>
          {elsewhere.map(({ pointer, detail }) => (
            <p key={`${pointer} ${detail}`}>{detail}</p>
          ))}
          {refusal.inTheWay ? <Link to={`/console/orders/${refusal.inTheWay}`}>Open that order</Link> : null}
          {refusal.before && order ? (
            <p>
              Before it was <Amount amount={refusal.before.now.gross} currency={order.currency} /> now and{' '}
              <Amount amount={refusal.before.monthly.gross} currency={order.currency} /> each month, with tax.
            </p>
          ) : null}
        </div>
      ) : null}
      {order && items.length > 0 ? (
        <ItemTable items={items} price={order.price} currency={order.currency} segment={account.segment}>
          {beside}
        </ItemTable>
      ) : (
        <StateView kind="empty" title="Nothing in this order yet">
          <p>Each line is one item. Numbers and SIM cards are kept for 30 minutes.</p>
        </StateView>
      )}
      {order && items.length > 0 && account.kind === 'PREPAID' ? <Wallet account={account.id} now={order.price?.now.gross} /> : null}
      <p role="status" className={isPricing ? 'cl-muted' : 'cl-unseen'}>
        {isPricing ? 'The price is being worked out.' : ''}
      </p>
      {needsPrice && noPrice ? <StateView kind="error" title="The price could not be worked out" failure={asFailure(noPrice)} onRetry={refetch} /> : null}
      {mayOrder ? (
        <Flex wrap gap="small">
          <LineDialog account={account} disabled={isWorking} onSave={(wish) => save([...wishes, wish], wishes.length)} />
          {items.length > 0 ? (
            <Button type="primary" loading={busy} disabled={isWorking || !order?.price} onClick={() => void run('The order was not sent', submit)}>
              Submit order
            </Button>
          ) : null}
        </Flex>
      ) : null}
    </section>
  )
}
