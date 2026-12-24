import { useId } from 'react'
import type { OrderItem, OrderTask } from '../generated/commerce'
import { StatusTag } from '../ui'
import { columnsOf, TASK_STATES, TASKS, titleOf } from './words'

export function Plan({ items, tasks }: { items: OrderItem[]; tasks: OrderTask[] }) {
  const id = useId()
  const columns = columnsOf(tasks)
  const steps = Array.from({ length: Math.max(0, ...columns.values()) + 1 }, (_, step) => step)
  const placeOf = new Map(items.map((item, place) => [item.id, place + 1]))
  const itemOf = new Map(tasks.map((task) => [task.id, task.itemId]))

  function waitsFor({ itemId, dependsOn }: OrderTask) {
    const others = [...new Set(dependsOn.flatMap((before) => itemOf.get(before) ?? []))].filter((other) => other !== itemId)
    return others.map((other) => `item ${String(placeOf.get(other))}`).join(' and ')
  }

  return (
    <section aria-labelledby={id}>
      <h2 id={id}>Steps</h2>
      <div className="cl-wide" role="region" aria-labelledby={id} tabIndex={0}>
        <table className="cl-plan" aria-labelledby={id}>
          <thead>
            <tr>
              <th scope="col">Item</th>
              {steps.map((step) => (
                <th key={step} scope="col">
                  {step + 1}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {items.map((item, place) => (
              <tr key={item.id}>
                <th scope="row">
                  {place + 1}. {titleOf(item)}
                </th>
                {steps.map((step) => {
                  const task = tasks.find(({ id: known, itemId }) => itemId === item.id && columns.get(known) === step)
                  const other = task ? waitsFor(task) : ''
                  return (
                    <td key={step}>
                      {task ? (
                        <>
                          <span className="cl-bill-title">{TASKS[task.kind]}</span>
                          <StatusTag state={task.state} states={TASK_STATES} />
                          {other ? <span className="cl-muted cl-bill-title">After {other}</span> : null}
                        </>
                      ) : null}
                    </td>
                  )
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}
