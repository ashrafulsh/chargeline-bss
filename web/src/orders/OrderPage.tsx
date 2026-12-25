import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { ifStill, oncePerContent } from '../api/request'
import { getReadOrderQueryKey, releaseOrder, useReadOrder, type Order } from '../generated/commerce'
import { usePerson } from '../session/person'
import { asFailure, ConfirmAction, PageHeader, StateView, StatusTag, When } from '../ui'
import { Cart, usePutOrder } from './Cart'
import { ItemTable } from './ItemTable'
import { Plan } from './Plan'
import { nameOf, ORDER_STATES } from './words'

interface ReleaseProps {
  order: Order
  onReleased: () => void
}

function Release({ order, onReleased }: ReleaseProps) {
  const client = useQueryClient()
  const put = usePutOrder()
  const [once] = useState(oncePerContent)
  return (
    <ConfirmAction
      safe
      askReason
      action="Release order"
      object={nameOf(order)}
      keep="Let it wait"
      effect="The order goes on although the account then owes more than its credit limit."
      onConfirm={async (reason) => {
        const release = { reason }
        try {
          await put(await releaseOrder(order.id, release, { headers: { ...ifStill(order.version).headers, ...once(release).headers } }))
          onReleased()
        } catch (thrown) {
          void client.invalidateQueries({ queryKey: getReadOrderQueryKey(order.id) })
          throw thrown
        }
      }}
    />
  )
}

function Placed({ order, onReleased }: ReleaseProps) {
  const { state, submittedAt, completedAt, items, price, currency, account, tasks } = order
  const mayRelease = usePerson().permissions.includes('order.credit.release')
  return (
    <>
      <section aria-label="About this order">
        {state === 'HELD' ? (
          <div className="cl-state">
            <p>With this order the account would owe more than its credit limit allows.</p>
            {mayRelease ? <Release order={order} onReleased={onReleased} /> : <p>An agent supervisor can release it.</p>}
          </div>
        ) : null}
        <dl className="cl-facts cl-facts-words">
          {submittedAt ? (
            <>
              <dt>Sent</dt>
              <dd>
                <When at={submittedAt} />
              </dd>
            </>
          ) : null}
          {completedAt ? (
            <>
              <dt>Finished</dt>
              <dd>
                <When at={completedAt} />
              </dd>
            </>
          ) : null}
        </dl>
        <ItemTable items={items} price={price} currency={currency} segment={account.segment} />
      </section>
      <Plan items={items} tasks={tasks} />
    </>
  )
}

function Shown({ order }: { order: Order }) {
  const { state, customer, account } = order
  const mayOpen = usePerson().permissions.includes('customer.read')
  const [done, setDone] = useState('')
  const status = useRef<HTMLParagraphElement>(null)
  const isHeld = state === 'HELD'
  useEffect(() => {
    if (done && !isHeld) status.current?.focus()
  }, [done, isHeld])
  const whose = `${customer.name}, ${account.number}`
  return (
    <>
      <PageHeader title={state === 'DRAFT' ? 'New order' : nameOf(order)}>
        <p className="cl-under-title">
          <StatusTag state={state} states={ORDER_STATES} />
          {mayOpen ? <Link to={`/console/customers/${customer.id}?tab=accounts&account=${account.id}`}>{whose}</Link> : whose}
        </p>
      </PageHeader>
      <p ref={status} role="status" tabIndex={-1} className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      {state === 'DRAFT' ? (
        <Cart
          order={order}
          account={account}
          onSubmitted={(answer) => {
            setDone(`The order was sent. Its number is ${nameOf(answer)}.`)
          }}
        />
      ) : (
        <Placed
          order={order}
          onReleased={() => {
            setDone('The order was released and goes on.')
          }}
        />
      )}
    </>
  )
}

export function OrderPage() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useReadOrder<Order, Error>(id)
  if (data) return <Shown key={data.id} order={data} />
  return error ? (
    <StateView kind="error" title="This order could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the order" />
  )
}
