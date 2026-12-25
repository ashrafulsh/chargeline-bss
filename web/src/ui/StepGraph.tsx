import { useId, type ReactNode } from 'react'
import { StatusTag, type StateMap } from './StatusTag'

export interface Step {
  id: string
  row: string
  title: string
  state: string
  after: string[]
  note?: ReactNode
  stuck?: boolean
}

interface StepGraphProps {
  title: string
  rowTitle: string
  rows: { id: string; name: string; title: string }[]
  steps: Step[]
  states: StateMap
}

export function columnsOf(steps: Pick<Step, 'id' | 'after'>[]) {
  const byId = new Map(steps.map((step) => [step.id, step]))
  const known = new Map<string, number>()
  const columnOf = ({ id, after }: Pick<Step, 'id' | 'after'>): number => {
    const found = known.get(id)
    if (found !== undefined) return found
    const column = Math.max(-1, ...after.flatMap((before) => byId.get(before) ?? []).map(columnOf)) + 1
    known.set(id, column)
    return column
  }
  steps.forEach(columnOf)
  return known
}

export function StepGraph({ title, rowTitle, rows, steps, states }: StepGraphProps) {
  const id = useId()
  const columns = columnsOf(steps)
  const numbers = Array.from({ length: Math.max(0, ...columns.values()) + 1 }, (_, column) => column)
  const nameOf = new Map(rows.map(({ id: row, name }) => [row, name]))
  const rowOf = new Map(steps.map((step) => [step.id, step.row]))

  function waitsFor({ row, after }: Step) {
    const others = [...new Set(after.flatMap((before) => rowOf.get(before) ?? []))].filter((other) => other !== row)
    return others.map((other) => nameOf.get(other)).join(' and ')
  }

  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      <div className="cl-wide" role="region" aria-labelledby={id} tabIndex={0}>
        <table className="cl-plan" aria-labelledby={id}>
          <thead>
            <tr>
              <th scope="col">{rowTitle}</th>
              {numbers.map((column) => (
                <th key={column} scope="col">
                  {column + 1}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.id}>
                <th scope="row">{row.title}</th>
                {numbers.map((column) => {
                  const step = steps.find(({ id: known, row: own }) => own === row.id && columns.get(known) === column)
                  const other = step ? waitsFor(step) : ''
                  return (
                    <td key={column} className={step?.stuck ? 'cl-stuck' : undefined}>
                      {step ? (
                        <>
                          <span className="cl-bill-title">{step.title}</span>
                          <StatusTag state={step.state} states={states} />
                          {other ? <span className="cl-muted cl-bill-title">After {other}</span> : null}
                          {step.note ? <span className="cl-muted cl-bill-title">{step.note}</span> : null}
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
