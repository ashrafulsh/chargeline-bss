import type { OrderItem, OrderTask } from '../generated/commerce'
import { StepGraph, When } from '../ui'
import { TASK_STATES, TASKS, titleOf } from './words'

const MONEY_BACK = { OPEN: 'The money is being given back', DONE: 'The money is back on the wallet', CASE: 'The money could not be given back' }

const UNDO = { OPEN: 'Being undone in the network', DONE: 'Undone in the network', CASE: 'Could not be undone' }

const NOT_PAID: Record<string, string> = {
  'wallet.insufficient': 'The wallet has too little. Add money and order again.',
  'purchase.cancelled': 'This item was taken back before it was paid. Order it again.',
  'purchase.not-possible': 'This item cannot be paid from the wallet. Nothing was taken.',
}

function Note({ task }: { task: OrderTask }) {
  const isPayment = task.kind === 'COLLECT_PREPAID'
  const refusal = isPayment && task.note ? NOT_PAID[task.note] : undefined
  if (refusal) return refusal
  if (task.undo) return (isPayment ? MONEY_BACK : UNDO)[task.undo]
  if (task.waitsUntil) {
    return (
      <>
        On <When at={task.waitsUntil} />
      </>
    )
  }
  const attempts = task.attempts ?? 0
  if (attempts > 1 && isPayment) return `Asked ${String(attempts)} times`
  return attempts > 1 ? `Sent ${String(attempts)} times` : null
}

export function Plan({ items, tasks }: { items: OrderItem[]; tasks: OrderTask[] }) {
  return (
    <StepGraph
      title="Steps"
      rowTitle="Item"
      rows={items.map((item, place) => ({ id: item.id, name: `item ${String(place + 1)}`, title: `${String(place + 1)}. ${titleOf(item)}` }))}
      steps={tasks.map((task) => ({
        id: task.id,
        row: task.itemId,
        title: TASKS[task.kind],
        state: task.state,
        after: task.dependsOn,
        note: <Note task={task} />,
        stuck: task.state === 'FAILED' || task.undo === 'CASE',
      }))}
      states={TASK_STATES}
    />
  )
}
