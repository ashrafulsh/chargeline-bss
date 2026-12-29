import { useState, type ReactNode } from 'react'
import { Link, useLocation, type Location } from 'react-router'
import { ifStill, oncePerContent } from '../api/request'
import { changeAccount, openAccount, readAccount, type Account, type AccountKind, type Customer, type CustomerSegment, type Risk } from '../generated/commerce'
import { Balances } from '../balances/Balances'
import { usePerson } from '../session/person'
import { Amount, Button, ConfirmAction, Flex, FormPage, LeaveGuard, LinkButton, StateView, StatusTag, useAddress, useFormats, useFormValue, When } from '../ui'
import { Lines } from '../lines/Lines'
import { Usage } from '../usage/Usage'
import { AccountKindField, StaysHere, TermsFields } from './fields'
import { ACCOUNT_STATES, ACCOUNTS, BUYS_AS, cycleOf, RISKS, termsOf, type Terms } from './words'

interface Changed extends Terms {
  segment: CustomerSegment
  risk: Risk
}

interface Given {
  customer: Customer
  mayWrite: boolean
  onChanged: () => Promise<void>
}

function initialOf({ cycleDay, nextCycleDay, paymentTermsDays, creditLimit, segment, risk }: Account): Changed {
  return { cycleDay: String(nextCycleDay ?? cycleDay), paymentTermsDays: String(paymentTermsDays), creditLimit: creditLimit ?? '', segment, risk }
}

function ChangeTerms({ account, onChanged, onDone }: { account: Account; onChanged: () => Promise<void>; onDone: () => void }) {
  async function save({ segment, risk, ...terms }: Changed) {
    await changeAccount(account.id, { ...termsOf(account.kind, terms), segment, risk }, ifStill(account.version))
    await onChanged()
    onDone()
  }

  return (
    <FormPage<Changed>
      submit="Save terms"
      saved=""
      failureTitle="The terms were not saved"
      initial={initialOf(account)}
      onSave={save}
      onLoadNewer={async () => {
        const newer = await readAccount(account.id)
        await onChanged()
        return initialOf(newer)
      }}
      beside={({ changed }) => (
        <>
          <Button onClick={onDone}>Cancel</Button>
          {changed ? <StaysHere /> : null}
        </>
      )}
    >
      <TermsFields limit={account.creditLimit ?? ''} kind={account.kind} />
    </FormPage>
  )
}

function OneAccount({ account, mayWrite, onChanged }: { account: Account; mayWrite: boolean; onChanged: () => Promise<void> }) {
  const { count, day } = useFormats()
  const [changing, setChanging] = useState(false)
  const { number, kind, state, creditLimit, currency, paymentTermsDays, segment, risk, zone, openedAt, closedAt } = account

  const turnTo = (next: Account['state']) => async () => {
    await changeAccount(account.id, { state: next }, ifStill(account.version))
    await onChanged()
  }

  if (changing) {
    return (
      <ChangeTerms
        account={account}
        onChanged={onChanged}
        onDone={() => {
          setChanging(false)
        }}
      />
    )
  }
  return (
    <section aria-label={`Account ${number}`}>
      <dl className="cl-facts cl-facts-words">
        <dt>Account number</dt>
        <dd className="cl-figures">{number}</dd>
        <dt>State</dt>
        <dd>
          <StatusTag state={state} states={ACCOUNT_STATES} />
        </dd>
        <dt>Kind</dt>
        <dd>{ACCOUNTS[kind].label}</dd>
        <dt>Period begins</dt>
        <dd>{cycleOf(account, day)}</dd>
        {kind === 'POSTPAID' ? (
          <>
            <dt>Time to pay</dt>
            <dd>{paymentTermsDays === 1 ? '1 day' : `${count(paymentTermsDays)} days`}</dd>
            <dt>Credit limit</dt>
            <dd>{creditLimit === undefined ? 'None' : <Amount amount={creditLimit} currency={currency} />}</dd>
          </>
        ) : null}
        <dt>Buys as</dt>
        <dd>{BUYS_AS[segment].label}</dd>
        <dt>Risk</dt>
        <dd>{RISKS[risk]}</dd>
        <dt>Currency and time zone</dt>
        <dd>
          {currency}, {zone}
        </dd>
        <dt>Opened</dt>
        <dd>
          <When at={openedAt} />
        </dd>
        {closedAt ? (
          <>
            <dt>Closed</dt>
            <dd>
              <When at={closedAt} />
            </dd>
          </>
        ) : null}
      </dl>
      <Flex wrap gap="small">
        <LinkButton to={`/console/accounts/${account.id}/notifications`}>See the messages</LinkButton>
        {mayWrite && state !== 'CLOSED' ? (
          <>
            <Button
              onClick={() => {
                setChanging(true)
              }}
            >
              Change terms
            </Button>
            {state === 'OPEN' ? (
              <ConfirmAction
                action="Start final billing"
                object={number}
                effect="The account waits for its last bill. Until it is closed, a new line opens it again, and so can you."
                onConfirm={turnTo('FINAL_BILLING')}
              />
            ) : (
              <>
                <ConfirmAction safe action="Open again" object={number} effect="The account can have lines again." keep="Not now" onConfirm={turnTo('OPEN')} />
                <ConfirmAction action="Close account" object={number} effect="A closed account cannot be opened again." onConfirm={turnTo('CLOSED')} />
              </>
            )}
          </>
        ) : null}
      </Flex>
    </section>
  )
}

function NewTerms() {
  const kind = useFormValue<AccountKind>(['kind'])
  return (
    <>
      <AccountKindField />
      {kind ? <TermsFields kind={kind} /> : null}
    </>
  )
}

function OpenAccount({ customer, onChanged, onDone }: { customer: Customer; onChanged: () => Promise<void>; onDone: (id?: string) => void }) {
  const [once] = useState(oncePerContent)
  const { pathname } = useLocation()
  const staysOn = (next: Location) => next.pathname === pathname && new URLSearchParams(next.search).get('tab') === 'accounts'

  async function open({ kind, ...terms }: Terms & { kind: AccountKind }) {
    const wanted = { kind, ...termsOf(kind, terms) }
    const { id } = await openAccount(customer.id, wanted, once(wanted))
    await onChanged()
    onDone(id)
  }

  return (
    <FormPage<Terms & { kind: AccountKind }>
      submit="Open account"
      saved=""
      failureTitle="The account was not opened"
      initial={{ cycleDay: '1' }}
      onSave={open}
      beside={({ changed }) => (
        <>
          <Button
            onClick={() => {
              onDone()
            }}
          >
            Cancel
          </Button>
          {changed ? <LeaveGuard staysOn={staysOn} /> : null}
        </>
      )}
    >
      <NewTerms />
    </FormPage>
  )
}

function useShown({ accounts }: Customer) {
  const { params } = useAddress()
  return accounts.find(({ id }) => id === params.get('account')) ?? accounts[0]
}

function AccountList({ customer, shown, tab, children }: { customer: Customer; shown: Account; tab: string; children?: ReactNode }) {
  return (
    <nav aria-label="Accounts" className="cl-versions">
      <ul>
        {customer.accounts.map((account) => (
          <li key={account.id}>
            <Link to={{ search: `?tab=${tab}&account=${account.id}` }} aria-current={account === shown ? 'page' : undefined}>
              {account.number}
            </Link>
            <StatusTag state={account.state} states={ACCOUNT_STATES} />
          </li>
        ))}
      </ul>
      {children}
    </nav>
  )
}

export function Accounts({ customer, mayWrite, onChanged }: Given) {
  const { tenant } = usePerson()
  const { change } = useAddress()
  const shown = useShown(customer)
  const [opening, setOpening] = useState(false)
  const { state } = customer
  const mayOpen = mayWrite && state === 'ACTIVE'

  if (opening) {
    return (
      <OpenAccount
        customer={customer}
        onChanged={onChanged}
        onDone={(id) => {
          setOpening(false)
          if (id) change({ account: id })
        }}
      />
    )
  }
  const another = mayOpen ? (
    <Button
      onClick={() => {
        setOpening(true)
      }}
    >
      New account
    </Button>
  ) : null
  if (!shown) {
    return (
      <StateView kind="empty" title="No account yet">
        <p>An account holds the lines and the bills of {tenant?.name ?? 'this operator'} for the customer.</p>
        {another}
      </StateView>
    )
  }
  return (
    <div className="cl-offer">
      <AccountList customer={customer} shown={shown} tab="accounts">
        {another}
      </AccountList>
      <div key={shown.id}>
        <OneAccount account={shown} mayWrite={mayWrite} onChanged={onChanged} />
        <Lines account={shown} />
      </div>
    </div>
  )
}

function OfOneAccount({ customer, tab, children }: { customer: Customer; tab: string; children: (account: Account) => ReactNode }) {
  const shown = useShown(customer)
  if (!shown) return <StateView kind="empty" title="No account yet" />
  return (
    <div className="cl-offer">
      <AccountList customer={customer} shown={shown} tab={tab} />
      <div key={shown.id}>{children(shown)}</div>
    </div>
  )
}

export function AccountBalances({ customer }: { customer: Customer }) {
  return (
    <OfOneAccount customer={customer} tab="balances">
      {(account) => <Balances account={account} />}
    </OfOneAccount>
  )
}

export function AccountUsage({ customer }: { customer: Customer }) {
  return (
    <OfOneAccount customer={customer} tab="usage">
      {(account) => <Usage account={account} />}
    </OfOneAccount>
  )
}
