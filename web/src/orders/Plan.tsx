import type { OrderItem, OrderTask } from '../generated/commerce'
import { StepGraph, When } from '../ui'
import { TASK_STATES, TASKS, titleOf } from './words'

const UNDO = { OPEN: 'Being undone in the network', DONE: 'Undone in the network', CASE: 'Could not be undone' }

function Note({ task }: { task: OrderTask }) {
  if (task.undo) return UNDO[task.undo]
  if (task.waitsUntil) {
    return (
      <>
        On <When at={task.waitsUntil} />
      </>
    )
  }
  const attempts = task.attempts ?? 0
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
