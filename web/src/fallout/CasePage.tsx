import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { oncePerContent } from '../api/request'
import {
  assignFalloutCase,
  getListFalloutCasesQueryKey,
  getReadFalloutCaseQueryKey,
  getReadOrderQueryKey,
  repairFalloutCase,
  useReadFalloutCase,
  useReadOrder,
  type FalloutCase,
  type FalloutEntry,
  type FalloutRepair,
  type Order,
  type Repair,
} from '../generated/commerce'
import { FreeSelect, NUMBERS, SIMS, type Choice } from '../orders/FreeSelect'
import { Plan } from '../orders/Plan'
import { whileItMoves } from '../orders/words'
import { usePerson } from '../session/person'
import { asFailure, ConfirmAction, Flex, Input, PageHeader, StateView, StatusTag, When } from '../ui'
import { answerOf, CASE_STATES, CODES, DUE, dueOf, REPAIRS, stepOf } from './words'

const LONGEST_REFERENCE = 120

const EFFECTS: Record<Repair, string> = {
  RETRY: 'The step is sent again. If it fails again, it comes back to this list.',
  CHANGE_NUMBER: 'The line gets the number you choose, and the old one is free again.',
  CHANGE_SIM: 'The line gets the SIM card you choose, and the old one is free again.',
  MARK_DONE: 'Chargeline believes you that the network has done this, and the order goes on. Do it only with a proof.',
  ROLL_BACK: 'This item and every item that waits for it are undone and end as failed. The rest of the order goes on.',
}

interface RepairProps {
  entry: FalloutEntry
  repair: Repair
  onRepaired: () => void
}

function RepairAction({ entry, repair, onRepaired }: RepairProps) {
  const client = useQueryClient()
  const id = useId()
  const [once] = useState(oncePerContent)
  const [choice, setChoice] = useState<Choice>()
  const [reference, setReference] = useState('')
  const needsChoice = repair === 'CHANGE_NUMBER' || repair === 'CHANGE_SIM'
  const needsReference = repair === 'MARK_DONE'
  return (
    <ConfirmAction
      askReason
      safe={repair !== 'ROLL_BACK' && repair !== 'MARK_DONE'}
      action={REPAIRS[repair]}
      object={entry.orderNumber}
      keep="Not now"
      blocked={(needsChoice && !choice) || (needsReference && !reference.trim())}
      onClosed={() => {
        setChoice(undefined)
        setReference('')
      }}
      onConfirm={async (reason) => {
        const wish: FalloutRepair = {
          repair,
          reason,
          ...(needsReference ? { reference: reference.trim() } : {}),
          ...(repair === 'CHANGE_NUMBER' && choice ? { msisdnId: choice.value } : {}),
          ...(repair === 'CHANGE_SIM' && choice ? { simCardId: choice.value } : {}),
        }
        try {
          client.setQueryData(getReadFalloutCaseQueryKey(entry.id), await repairFalloutCase(entry.id, wish, once(wish)))
          onRepaired()
        } catch (thrown) {
          void client.invalidateQueries({ queryKey: getReadFalloutCaseQueryKey(entry.id) })
          throw thrown
        } finally {
          void client.invalidateQueries({ queryKey: getReadOrderQueryKey(entry.orderId) })
          void client.invalidateQueries({ queryKey: getListFalloutCasesQueryKey() })
        }
      }}
      effect={() => (
        <>
          <p>{EFFECTS[repair]}</p>
          {needsChoice ? <FreeSelect stock={repair === 'CHANGE_NUMBER' ? NUMBERS : SIMS} value={choice} onChange={setChoice} /> : null}
          {needsReference ? (
            <div className="cl-field">
              <label htmlFor={id}>Proof, for example the number of a ticket</label>
              <Input
                id={id}
                autoComplete="off"
                maxLength={LONGEST_REFERENCE}
                value={reference}
                onChange={(event) => {
                  setReference(event.target.value)
                }}
              />
            </div>
          ) : null}
        </>
      )}
    />
  )
}

function Take({ entry }: { entry: FalloutEntry }) {
  const client = useQueryClient()
  const [once] = useState(oncePerContent)
  return (
    <ConfirmAction
      safe
      action="Take this case"
      object={entry.orderNumber}
      keep="Not now"
      effect="Your name stands beside it, so nobody else begins with it."
      onConfirm={async () => {
        client.setQueryData(getReadFalloutCaseQueryKey(entry.id), await assignFalloutCase(entry.id, once({ id: entry.id })))
        await client.invalidateQueries({ queryKey: getListFalloutCasesQueryKey() })
      }}
    />
  )
}

function Facts({ entry }: { entry: FalloutEntry }) {
  return (
    <dl className="cl-facts cl-facts-words">
      <dt>Step</dt>
      <dd>{stepOf(entry)}</dd>
      {entry.line ? (
        <>
          <dt>Line</dt>
          <dd className="cl-figures">{entry.line}</dd>
        </>
      ) : null}
      <dt>Stuck since</dt>
      <dd>
        <When at={entry.openedAt} />
      </dd>
      {entry.resolvedAt ? (
        <>
          <dt>Solved</dt>
          <dd>
            <When at={entry.resolvedAt} />
            {entry.repair ? `, ${REPAIRS[entry.repair].toLowerCase()}` : ''}
          </dd>
        </>
      ) : (
        <>
          <dt>Due</dt>
          <dd>
            <When at={entry.dueAt} /> <StatusTag state={dueOf(entry)} states={DUE} />
          </dd>
        </>
      )}
      {entry.assignee ? (
        <>
          <dt>Taken by</dt>
          <dd>{entry.assignee}</dd>
        </>
      ) : null}
      {entry.reason ? (
        <>
          <dt>Reason</dt>
          <dd>{entry.reason}</dd>
        </>
      ) : null}
      {entry.reference ? (
        <>
          <dt>Proof</dt>
          <dd>{entry.reference}</dd>
        </>
      ) : null}
    </dl>
  )
}

function Tries({ tries }: Pick<FalloutCase, 'tries'>) {
  const id = useId()
  if (tries.length === 0) return null
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>What the network answered</h2>
      <table className="cl-values" aria-labelledby={id}>
        <thead>
          <tr>
            <th scope="col">Answer</th>
            <th scope="col">When</th>
          </tr>
        </thead>
        <tbody>
          {tries.toReversed().map(({ commandId, answer, at }, place) => (
            <tr key={`${commandId ?? ''} ${at} ${String(place)}`}>
              <th scope="row">{answerOf(answer)}</th>
              <td>
                <When at={at} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  )
}

function OrderPlan({ id }: { id: string }) {
  const { data, error, refetch } = useReadOrder<Order, Error>(id, {
    query: { refetchInterval: ({ state }) => (state.data ? whileItMoves(state.data as unknown as Order) : false) },
  })
  if (data) return <Plan items={data.items} tasks={data.tasks} />
  return error ? (
    <StateView kind="error" title="The steps could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" label="Loading the steps" />
  )
}

function Shown({ found: { case: entry, repairs, tries } }: { found: FalloutCase }) {
  const mayRepair = usePerson().permissions.includes('order.fallout.resolve')
  const [done, setDone] = useState('')
  const status = useRef<HTMLParagraphElement>(null)
  useEffect(() => {
    if (done) status.current?.focus()
  }, [done])
  return (
    <>
      <PageHeader title={`${CODES[entry.code].word}: ${entry.orderNumber}`}>
        <p className="cl-under-title">
          <StatusTag state={entry.state} states={CASE_STATES} />
          <Link to={`/console/orders/${entry.orderId}`}>
            {entry.customer}, order {entry.orderNumber}
          </Link>
        </p>
      </PageHeader>
      <p ref={status} role="status" tabIndex={-1} className={done ? 'cl-good' : 'cl-unseen'}>
        {done}
      </p>
      <section aria-label="About this case">
        <p>{CODES[entry.code].text}</p>
        <Facts entry={entry} />
        {mayRepair && entry.state !== 'RESOLVED' ? (
          <Flex wrap gap="small">
            {(Object.keys(REPAIRS) as Repair[])
              .filter((repair) => repairs.includes(repair))
              .map((repair) => (
                <RepairAction
                  key={repair}
                  entry={entry}
                  repair={repair}
                  onRepaired={() => {
                    setDone('The repair was taken. The steps below show how the order goes on.')
                  }}
                />
              ))}
            {entry.assignee ? null : <Take entry={entry} />}
          </Flex>
        ) : null}
      </section>
      <OrderPlan id={entry.orderId} />
      <Tries tries={tries} />
    </>
  )
}

export function CasePage() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useReadFalloutCase<FalloutCase, Error>(id)
  if (data) return <Shown key={data.case.id} found={data} />
  return error ? (
    <StateView kind="error" title="This case could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the case" />
  )
}
