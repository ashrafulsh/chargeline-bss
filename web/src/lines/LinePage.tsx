import { useQueryClient } from '@tanstack/react-query'
import { Fragment, useId, useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { ifStill, oncePerContent, RequestFailed } from '../api/request'
import {
  addAddOn,
  changePlan,
  getReadSubscriptionQueryKey,
  resumeSubscription,
  suspendSubscription,
  terminateSubscription,
  useReadSubscription,
  withdrawTermination,
  type LineAction,
  type OfferingKind,
  type PlanChangeWhen,
  type SellableOffering,
  type Subscription,
  type SubscriptionItem,
  type SuspensionReason,
} from '../generated/commerce'
import { Wallet } from '../balances/Wallet'
import { usePerson } from '../session/person'
import { asFailure, ConfirmAction, Flex, Input, OneOf, PageHeader, StateView, StatusTag, useFormats, wallTime, When } from '../ui'
import { OfferSelect } from './OfferSelect'
import { REASONS, STATES, STEPS } from './words'

const COMMERCE = '/api/commerce/v1/'
const DAY = 10
const EVERY_TWO_SECONDS = 2_000
const NO_OTHER = 'No other offer fits this line'

const nameOf = ({ number, accessRef }: Subscription) => number ?? accessRef ?? 'Line without a number'

const runningOf = ({ items }: Subscription) => items.filter(({ role }) => role === 'MAIN').find(({ to }) => !to || Date.parse(to) > Date.now())

const whileItMoves = ({ applying, openOrders }: Subscription) => (applying || openOrders.some(({ waiting }) => !waiting) ? EVERY_TWO_SECONDS : false)

function useAct(line: Subscription) {
  const client = useQueryClient()
  const [once, startAnew] = useState(oncePerContent)
  const [known] = getReadSubscriptionQueryKey(line.id)

  return async (send: (options: { headers: Record<string, string> }) => Promise<Subscription>, content: object) => {
    const headers = { ...ifStill(line.version).headers, ...once(content).headers }
    try {
      const answer = await send({ headers })
      startAnew(oncePerContent)
      await client.cancelQueries({ queryKey: getReadSubscriptionQueryKey(line.id) })
      client.setQueryData<Subscription>(getReadSubscriptionQueryKey(line.id), (shown) =>
        shown && Number(shown.version) > Number(answer.version) ? shown : answer,
      )
      void client.invalidateQueries({ predicate: ({ queryKey: [address] }) => String(address).startsWith(COMMERCE) && address !== known })
    } catch (thrown) {
      void client.invalidateQueries({ queryKey: getReadSubscriptionQueryKey(line.id) })
      if (!(thrown instanceof RequestFailed) || !thrown.lines?.length) throw thrown
      throw new Error(`${thrown.message} First change or end ${thrown.lines.map(({ name }) => name).join(', ')}.`, { cause: thrown })
    }
  }
}

function ChangePlan({ line }: { line: Subscription }) {
  const act = useAct(line)
  const { day } = useFormats()
  const [offer, setOffer] = useState<string>()
  const [when, setWhen] = useState<PlanChangeWhen>()
  const running = runningOf(line)
  return (
    <ConfirmAction
      safe
      action="Change plan"
      object={nameOf(line)}
      keep="Keep the plan"
      blocked={!offer || !when}
      onClosed={() => {
        setOffer(undefined)
        setWhen(undefined)
      }}
      onConfirm={async () => {
        if (!offer || !when) return
        const change = { offeringVersionId: offer, when }
        await act((options) => changePlan(line.id, change, options), change)
      }}
      effect={() => (
        <>
          <OfferSelect
            segment={line.account.segment}
            value={offer}
            nothing={NO_OTHER}
            isFitting={({ kind, code }) => kind === running?.kind && code !== running.code}
            onChange={({ versionId }) => {
              setOffer(versionId)
            }}
          />
          <div className="cl-field">
            <OneOf
              label="When it starts"
              {...(when ? { value: when } : {})}
              onChange={(chosen) => {
                setWhen(chosen as PlanChangeWhen)
              }}
              choices={[
                { value: 'NOW', label: 'Now', text: `${running?.name ?? 'The offer'} ends at the same moment, and what is left of its allowances is lost.${line.account.kind === 'PREPAID' ? ' The money for its last days does not come back.' : ''}` },
                { value: 'NEXT_CYCLE', label: 'With the next period', text: `On ${day(line.account.nextCycleStart)}, without a gap.` },
              ]}
            />
          </div>
        </>
      )}
    />
  )
}

function AddExtra({ line }: { line: Subscription }) {
  const act = useAct(line)
  const { day } = useFormats()
  const [offer, setOffer] = useState<SellableOffering>()
  const running = runningOf(line)
  return (
    <ConfirmAction
      safe
      action="Add an extra"
      object={nameOf(line)}
      keep="Not now"
      blocked={!offer}
      onClosed={() => {
        setOffer(undefined)
      }}
      onConfirm={async () => {
        if (!offer) return
        const wanted = { offeringVersionId: offer.versionId }
        await act((options) => addAddOn(line.id, wanted, options), wanted)
      }}
      effect={() => (
        <>
          <p>It starts now and ends when the period ends, on {day(line.account.nextCycleStart)}.</p>
          <OfferSelect
            segment={line.account.segment}
            value={offer?.versionId}
            nothing={NO_OTHER}
            isFitting={({ kind, terms }) => kind === 'ADDON' && terms.requiresCodes.includes(running?.code ?? '')}
            onChange={setOffer}
          />
          {line.account.kind === 'PREPAID' && offer?.oneTimePrice ? (
            <Wallet account={line.account.id} now={offer.oneTimePrice.gross} />
          ) : null}
        </>
      )}
    />
  )
}

function ReasonAction({
  line,
  action,
  reasons,
  send,
}: {
  line: Subscription
  action: 'Suspend' | 'Resume'
  reasons: SuspensionReason[]
  send: typeof suspendSubscription
}) {
  const act = useAct(line)
  const [chosen, setChosen] = useState<SuspensionReason>()
  const only = reasons.length === 1 ? reasons[0] : undefined
  const reason = chosen ?? only
  if (reasons.length === 0) return null
  const resumes = action === 'Resume'
  const stays = line.reasons.filter((set) => set !== reason)
  return (
    <ConfirmAction
      safe={resumes}
      action={action}
      object={nameOf(line)}
      keep={resumes ? 'Keep it suspended' : 'Keep it working'}
      blocked={!reason}
      onClosed={() => {
        setChosen(undefined)
      }}
      onConfirm={async () => {
        if (reason) await act((options) => send(line.id, { reason }, options), { action, reason })
      }}
      effect={() => (
        <>
          <p>
            {resumes
              ? stays.length > 0 && reason
                ? `The line stays suspended: ${stays.map((set) => REASONS[set].label.toLowerCase()).join(', ')}.`
                : 'The line works again when no reason is left.'
              : 'Nobody can call, write or surf on this line until every reason is lifted.'}
          </p>
          <OneOf
            label="Reason"
            {...(reason ? { value: reason } : {})}
            onChange={(next) => {
              setChosen(next as SuspensionReason)
            }}
            choices={reasons.map((value) => ({ value, ...REASONS[value] }))}
          />
        </>
      )}
    />
  )
}

function EndLine({ line }: { line: Subscription }) {
  const act = useAct(line)
  const id = useId()
  const today = wallTime(new Date().toISOString(), line.account.zone).slice(0, DAY)
  const [when, setWhen] = useState<string>()
  const [on, setOn] = useState('')
  return (
    <ConfirmAction
      action="End line"
      object={nameOf(line)}
      keep="Keep the line"
      blocked={!when || (when === 'DAY' && on < today)}
      onClosed={() => {
        setWhen(undefined)
        setOn('')
      }}
      onConfirm={async () => {
        const end = when === 'DAY' ? { on } : {}
        await act((options) => terminateSubscription(line.id, end, options), end)
      }}
      effect={() => (
        <>
          <p>An ended line never comes back. Its number goes to nobody else for 90 days.</p>
          <OneOf
            label="When it ends"
            {...(when ? { value: when } : {})}
            onChange={setWhen}
            choices={[
              { value: 'NOW', label: 'Now', text: 'The line stops at once.' },
              { value: 'DAY', label: 'After a day you choose', text: 'Until then the end can be taken back.' },
            ]}
          />
          {when === 'DAY' ? (
            <div className="cl-field">
              <label htmlFor={id}>Last day of service</label>
              <Input
                id={id}
                type="date"
                min={today}
                value={on}
                onChange={(event) => {
                  setOn(event.target.value)
                }}
              />
            </div>
          ) : null}
        </>
      )}
    />
  )
}

function TakeBackTheEnd({ line }: { line: Subscription }) {
  const act = useAct(line)
  return (
    <ConfirmAction
      safe
      action="Take back the end"
      object={nameOf(line)}
      keep="Let it end"
      effect="The line goes on as if nobody had asked for its end."
      onConfirm={() => act((options) => withdrawTermination(line.id, options), {})}
    />
  )
}

function Actions({ line }: { line: Subscription }) {
  const { permissions } = usePerson()
  const isMine = (reason: SuspensionReason) => reason === 'CUSTOMER' || (reason === 'FRAUD' && permissions.includes('subscription.fraud-suspend'))
  const mine = (Object.keys(REASONS) as SuspensionReason[]).filter(isMine)
  const can = (action: LineAction) => line.actions.includes(action)
  if (!permissions.includes('subscription.change') || line.actions.length === 0) return null
  return (
    <Flex wrap gap="small">
      {can('CHANGE_OFFER') ? <ChangePlan line={line} /> : null}
      {can('CHANGE_OFFER') && runningOf(line)?.kind !== 'BROADBAND' ? <AddExtra line={line} /> : null}
      {can('RESUME') ? (
        <ReasonAction line={line} action="Resume" send={resumeSubscription} reasons={mine.filter((reason) => line.reasons.includes(reason))} />
      ) : null}
      {can('SUSPEND') ? (
        <ReasonAction line={line} action="Suspend" send={suspendSubscription} reasons={mine.filter((reason) => !line.reasons.includes(reason))} />
      ) : null}
      {can('WITHDRAW') ? <TakeBackTheEnd line={line} /> : null}
      {can('TERMINATE') ? <EndLine line={line} /> : null}
    </Flex>
  )
}

function Part({ title, heads, children }: { title: string; heads: string[]; children: ReactNode }) {
  const id = useId()
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      <table className="cl-values" aria-labelledby={id}>
        <thead>
          <tr>
            {heads.map((head) => (
              <th key={head} scope="col">
                {head}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </section>
  )
}

function newestFirst(items: SubscriptionItem[]) {
  return [...items].sort((one, other) => Date.parse(other.from) - Date.parse(one.from))
}

const EXTRAS: OfferingKind = 'ADDON'

function Shown({ line }: { line: Subscription }) {
  const { state, applying, reasons, customer, account, iccid, accessRef, number, activatedAt, terminateAt, terminatedAt, items, history, openOrders } = line
  return (
    <>
      <PageHeader title={nameOf(line)}>
        <p className="cl-under-title">
          <StatusTag state={state} states={STATES} />
          {applying ? <span className="cl-muted">being applied</span> : null}
          <Link to={`/console/customers/${customer.id}?tab=accounts&account=${account.id}`}>
            {customer.name}, {account.number}
          </Link>
        </p>
      </PageHeader>
      <section aria-label="About this line">
        <dl className="cl-facts cl-facts-words">
          {reasons.length > 0 ? (
            <>
              <dt>Suspended because</dt>
              <dd>{reasons.map((reason) => REASONS[reason].label).join(', ')}</dd>
            </>
          ) : null}
          <dt>Offer</dt>
          <dd>{(runningOf(line) ?? newestFirst(items).find(({ kind }) => kind !== EXTRAS))?.name ?? 'None'}</dd>
          {iccid ? (
            <>
              <dt>SIM card</dt>
              <dd className="cl-figures">{iccid}</dd>
            </>
          ) : null}
          {accessRef && number ? (
            <>
              <dt>Access</dt>
              <dd>{accessRef}</dd>
            </>
          ) : null}
          {activatedAt ? (
            <>
              <dt>Active since</dt>
              <dd>
                <When at={activatedAt} />
              </dd>
            </>
          ) : null}
          {(terminatedAt ?? terminateAt) ? (
            <>
              <dt>{terminatedAt ? 'Ended' : 'Ends'}</dt>
              <dd>
                <When at={terminatedAt ?? terminateAt ?? ''} />
              </dd>
            </>
          ) : null}
          {openOrders.map((order) => (
            <Fragment key={order.id}>
              <dt>{order.waiting ? 'Waits for its day' : 'Being changed by'}</dt>
              <dd>
                <Link to={`/console/orders/${order.id}`}>{order.number}</Link>
              </dd>
            </Fragment>
          ))}
        </dl>
        <Actions line={line} />
      </section>
      <Part title="Offers" heads={['Offer', 'From', 'Until']}>
        {newestFirst(items).map((item) => (
          <tr key={item.id}>
            <th scope="row">{item.name}</th>
            <td>
              <When at={item.from} />
            </td>
            <td>{item.to ? <When at={item.to} /> : 'Open'}</td>
          </tr>
        ))}
      </Part>
      <Part title="History" heads={['What', 'When', 'Who']}>
        {history.map(({ version, action, reason, actor, at }) => (
          <tr key={version}>
            <th scope="row">
              {STEPS[action]}
              {reason ? `: ${REASONS[reason].label.toLowerCase()}` : ''}
            </th>
            <td>
              <When at={at} />
            </td>
            <td>{actor ?? 'Customer'}</td>
          </tr>
        ))}
      </Part>
    </>
  )
}

export function LinePage() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useReadSubscription<Subscription, Error>(id, {
    query: { refetchInterval: ({ state }) => (state.data ? whileItMoves(state.data as unknown as Subscription) : false) },
  })
  if (data) return <Shown key={data.id} line={data} />
  return error ? (
    <StateView kind="error" title="This line could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the line" />
  )
}
