import { useQueryClient } from '@tanstack/react-query'
import { useId, useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { ifStill, oncePerContent } from '../api/request'
import {
  addContact,
  changeCustomer,
  deleteContact,
  eraseCustomer,
  getListCustomersQueryKey,
  getReadCustomerQueryKey,
  makeContactPrimary,
  revealField,
  useReadCustomer,
  type Contact,
  type ContactKind,
  type Customer,
  type CustomerChange,
  type CustomerSegment,
  type ErasureReason,
  type Hidden,
  type Reveal,
  type RevealReason,
} from '../generated/commerce'
import { usePerson } from '../session/person'
import {
  asFailure,
  Button,
  ConfirmAction,
  Flex,
  focus,
  FormField,
  FormPage,
  Input,
  PageHeader,
  PageTabs,
  Select,
  StateView,
  StatusTag,
  useAddress,
  useFormats,
  useFormValue,
  When,
  type Failure,
} from '../ui'
import { AccountBalances, Accounts, AccountUsage } from './Accounts'
import { CustomerFields, EmailField, PhoneField, PostalFields, StaysHere } from './fields'
import { BUYS_AS, CONTACTS, contactsOf, ERASURE_REASONS, KINDS, optionsOf, placed, REVEAL_REASONS, STATES, type ContactFields } from './words'

const TABS = [
  { name: 'overview', label: 'Overview' },
  { name: 'accounts', label: 'Accounts' },
  { name: 'balances', label: 'Balances' },
  { name: 'usage', label: 'Usage' },
  { name: 'contacts', label: 'Contacts' },
]

function useMay() {
  const { permissions } = usePerson()
  return {
    write: permissions.includes('customer.write'),
    reveal: permissions.includes('customer.reveal-sensitive'),
    seeBalances: permissions.includes('balance.read'),
    seeUsage: permissions.includes('usage.read'),
    erase: permissions.includes('customer.erase'),
  }
}

function useTakeOver(id: string) {
  const client = useQueryClient()
  return async (changed?: Customer) => {
    if (changed) client.setQueryData(getReadCustomerQueryKey(id), changed)
    else await client.invalidateQueries({ queryKey: getReadCustomerQueryKey(id) })
    void client.invalidateQueries({ queryKey: getListCustomersQueryKey() })
  }
}

function Secret({ customer, what, shown, wanted }: { customer: string; what: string; shown: string; wanted: Omit<Reveal, 'reason'> }) {
  const may = useMay()
  const reasonId = useId()
  const [reason, setReason] = useState<RevealReason>()
  const [value, setValue] = useState<string>()
  const [hidden, setHidden] = useState(false)
  return (
    <span className="cl-secret">
      <span role="status" className="cl-long-text">
        {value ?? shown}
      </span>
      {value !== undefined ? (
        <Button
          ref={focus}
          aria-label={`Hide ${what}`}
          onClick={() => {
            setHidden(true)
            setValue(undefined)
          }}
        >
          Hide
        </Button>
      ) : may.reveal ? (
        <ConfirmAction
          focused={hidden}
          safe
          action="Show"
          object={what}
          name={`Show ${what}`}
          keep="Leave it hidden"
          blocked={!reason}
          onClosed={() => {
            setReason(undefined)
          }}
          onConfirm={async () => {
            if (!reason) return
            setValue((await revealField(customer, { ...wanted, reason })).value)
            setReason(undefined)
          }}
          effect={() => (
            <>
              <p>Your name, the time and the reason go into the audit trail.</p>
              <div className="cl-field">
                <label htmlFor={reasonId}>Reason</label>
                <Select id={reasonId} placeholder="Choose a reason" value={reason ?? null} options={optionsOf(REVEAL_REASONS)} onChange={setReason} />
              </div>
            </>
          )}
        />
      ) : null}
    </span>
  )
}

function Stored({ customer, what, state, field }: { customer: string; what: string; state: Hidden | undefined; field: 'BIRTH_DATE' | 'DOCUMENT' }) {
  if (state === undefined) return <span className="cl-muted">Not given</span>
  if (state === 'UNREADABLE') return <Unreadable />
  return <Secret customer={customer} what={what} shown="Hidden" wanted={{ field }} />
}

function Unreadable() {
  return <span className="cl-danger">Cannot be read</span>
}

function Edit({ customer, onDone }: { customer: Customer; onDone: () => void }) {
  const takeOver = useTakeOver(customer.id)
  const { refetch } = useReadCustomer<Customer, Error>(customer.id)
  const keeps = [...(customer.birthDate ? ['birthDate'] : []), ...(customer.document ? ['document'] : [])]
  const initialOf = ({ name, segment, parent }: Customer) => ({ name, segment, ...(parent ? { parentId: parent.id } : {}) })

  async function save({ name, segment, parentId, birthDate, documentNumber }: { name: string; segment?: CustomerSegment } & CustomerChange) {
    const change: CustomerChange = {
      name: name.trim(),
      ...(segment ? { segment } : {}),
      ...(birthDate ? { birthDate } : {}),
      ...(documentNumber?.trim() ? { documentNumber: documentNumber.trim() } : {}),
      ...(parentId && parentId !== customer.parent?.id ? { parentId } : {}),
      ...(customer.parent && !parentId ? { remove: ['PARENT'] } : {}),
    }
    await takeOver(await changeCustomer(customer.id, change, ifStill(customer.version)))
    onDone()
  }

  return (
    <FormPage
      submit="Save customer"
      saved=""
      failureTitle="The customer was not saved"
      initial={initialOf(customer)}
      onSave={save}
      onLoadNewer={async () => initialOf((await refetch({ throwOnError: true })).data ?? customer)}
      beside={({ changed }) => (
        <>
          <Button onClick={onDone}>Cancel</Button>
          {changed ? <StaysHere /> : null}
        </>
      )}
    >
      <CustomerFields kind={customer.kind} parent={customer.parent} keeps={keeps} />
    </FormPage>
  )
}

function Erase({ customer }: { customer: Customer }) {
  const takeOver = useTakeOver(customer.id)
  const [reason, setReason] = useState<ErasureReason>()
  const [name, setName] = useState('')
  const [reasonId, nameId] = [useId(), useId()]

  async function erase() {
    if (!reason) return
    await eraseCustomer(customer.id, { reason, displayName: name })
    await takeOver()
  }

  return (
    <ConfirmAction
      action="Erase personal data"
      object={customer.name}
      blocked={!reason || name.trim() !== customer.name.trim()}
      onConfirm={erase}
      onClosed={() => {
        setReason(undefined)
        setName('')
      }}
      effect={() => (
        <>
          <p>The name, birth date, document number and all contacts are gone for good. Nobody can bring them back.</p>
          <p>
            Bills keep the name and address they were sent with until their retention time ends. The audit trail keeps that this was done, without the name.
          </p>
          <div className="cl-field">
            <label htmlFor={reasonId}>Reason</label>
            <Select id={reasonId} placeholder="Choose a reason" value={reason ?? null} options={optionsOf(ERASURE_REASONS)} onChange={setReason} />
          </div>
          <div className="cl-field">
            <label htmlFor={nameId}>Type the name of the customer</label>
            <Input
              id={nameId}
              autoComplete="off"
              value={name}
              onChange={(event) => {
                setName(event.target.value)
              }}
            />
          </div>
        </>
      )}
    />
  )
}

function Overview({ customer }: { customer: Customer }) {
  const may = useMay()
  const takeOver = useTakeOver(customer.id)
  const [editing, setEditing] = useState(false)
  const { id, kind, segment, parent, birthDate, document, createdAt, closedAt, erasedAt, state, accounts } = customer
  const open = accounts.filter((account) => account.state !== 'CLOSED').length

  if (editing) {
    return (
      <Edit
        customer={customer}
        onDone={() => {
          setEditing(false)
        }}
      />
    )
  }
  return (
    <>
      <dl className="cl-facts cl-facts-words">
        <dt>Kind</dt>
        <dd>{KINDS[kind].label}</dd>
        <dt>Buys as</dt>
        <dd>{BUYS_AS[segment].label}</dd>
        {parent ? (
          <>
            <dt>Belongs to</dt>
            <dd>
              <Link to={`/console/customers/${parent.id}`}>{parent.name}</Link>
            </dd>
          </>
        ) : null}
        {kind === 'INDIVIDUAL' && !erasedAt ? (
          <>
            <dt>Birth date</dt>
            <dd>
              <Stored customer={id} what="birth date" state={birthDate} field="BIRTH_DATE" />
            </dd>
          </>
        ) : null}
        {erasedAt ? null : (
          <>
            <dt>{kind === 'INDIVIDUAL' ? 'Identity document' : 'Register number'}</dt>
            <dd>
              <Stored customer={id} what={kind === 'INDIVIDUAL' ? 'document number' : 'register number'} state={document} field="DOCUMENT" />
            </dd>
          </>
        )}
        <dt>Customer since</dt>
        <dd>
          <When at={createdAt} />
        </dd>
        {closedAt ? (
          <>
            <dt>Closed</dt>
            <dd>
              <When at={closedAt} />
            </dd>
          </>
        ) : null}
        {erasedAt ? (
          <>
            <dt>Personal data erased</dt>
            <dd>
              <When at={erasedAt} />
            </dd>
          </>
        ) : null}
      </dl>
      <Flex wrap gap="small">
        {state === 'ACTIVE' && may.write ? (
          <>
            <Button
              onClick={() => {
                setEditing(true)
              }}
            >
              Edit customer
            </Button>
            <ConfirmAction
              action="Close customer"
              object={customer.name}
              blocked={open > 0}
              effect={
                open > 0
                  ? 'Close every account of this customer first. You find them under Accounts.'
                  : 'A closed customer cannot order or get an account any more. This cannot be taken back.'
              }
              onConfirm={async () => {
                await takeOver(await changeCustomer(id, { state: 'CLOSED' }, ifStill(customer.version)))
              }}
            />
          </>
        ) : null}
        {state === 'CLOSED' && !erasedAt && may.erase ? <Erase customer={customer} /> : null}
      </Flex>
    </>
  )
}

function ContactActions({ customer, contact, alone }: { customer: Customer; contact: Contact; alone: boolean }) {
  const takeOver = useTakeOver(customer.id)
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<Failure>()
  const what = `${CONTACTS[contact.kind].label.toLowerCase()} ${contact.shown ?? ''}`.trim()

  async function prefer() {
    setRunning(true)
    setFailure(undefined)
    try {
      await takeOver(await makeContactPrimary(customer.id, contact.id))
    } catch (thrown) {
      setFailure(asFailure(thrown))
    } finally {
      setRunning(false)
    }
  }

  return (
    <Flex wrap gap="small">
      {contact.primary ? null : (
        <Button loading={running} aria-label={`Use first: ${what}`} onClick={() => void prefer()}>
          Use first
        </Button>
      )}
      {!contact.primary || alone ? (
        <ConfirmAction
          action="Delete"
          object={what}
          name={`Delete ${what}`}
          effect="Nobody can reach the customer this way any more."
          onConfirm={async () => {
            await deleteContact(customer.id, contact.id)
            await takeOver()
          }}
        />
      ) : null}
      {failure ? (
        <p role="alert" className="cl-danger">
          {failure.message}
        </p>
      ) : null}
    </Flex>
  )
}

interface NewWay extends ContactFields {
  kind: ContactKind
}

function WayFields() {
  const kind = useFormValue<ContactKind>(['kind'])
  return (
    <>
      <FormField name="kind" label="Kind">
        <Select options={optionsOf(CONTACTS)} />
      </FormField>
      {kind === 'EMAIL' ? <EmailField needed /> : null}
      {kind === 'PHONE' ? <PhoneField needed /> : null}
      {kind === 'ADDRESS' ? <PostalFields needed /> : null}
    </>
  )
}

function AddWay({ customer, onDone }: { customer: Customer; onDone: () => void }) {
  const takeOver = useTakeOver(customer.id)
  const [once] = useState(oncePerContent)

  async function add({ kind, email, phone, address }: NewWay) {
    const typed = kind === 'EMAIL' ? { email } : kind === 'PHONE' ? { phone } : { address }
    const [contact] = contactsOf(typed as ContactFields)
    if (!contact) return
    try {
      await takeOver(await addContact(customer.id, contact, once(contact)))
    } catch (thrown) {
      throw placed(asFailure(thrown), [contact], (pointer) => (pointer === '/kind' ? pointer : `/contacts/0${pointer}`))
    }
    onDone()
  }

  return (
    <FormPage<NewWay>
      submit="Add contact"
      saved=""
      failureTitle="The contact was not added"
      initial={{ kind: 'EMAIL' }}
      onSave={add}
      beside={({ changed }) => (
        <>
          <Button onClick={onDone}>Cancel</Button>
          {changed ? <StaysHere /> : null}
        </>
      )}
    >
      <WayFields />
    </FormPage>
  )
}

function Contacts({ customer }: { customer: Customer }) {
  const may = useMay()
  const [adding, setAdding] = useState(false)
  const { contacts, state, erasedAt } = customer
  const mayChange = may.write && state === 'ACTIVE'
  if (adding) {
    return (
      <AddWay
        customer={customer}
        onDone={() => {
          setAdding(false)
        }}
      />
    )
  }
  return (
    <>
      {contacts.length === 0 ? (
        <StateView kind="empty" title={erasedAt ? 'The contacts were erased' : 'No contact yet'}>
          {mayChange ? <p>Without one the customer gets no bill and no message.</p> : null}
        </StateView>
      ) : null}
      {(Object.keys(CONTACTS) as ContactKind[]).map((kind) => {
        const own = contacts.filter((contact) => contact.kind === kind)
        return own.length === 0 ? null : (
          <Ways key={kind} title={own.length === 1 ? CONTACTS[kind].label : CONTACTS[kind].plural}>
            {own.map((contact) => (
              <li key={contact.id}>
                <span>
                  {contact.unreadable ? (
                    <Unreadable />
                  ) : contact.shown === undefined ? (
                    <span className="cl-muted">Erased</span>
                  ) : (
                    <Secret
                      customer={customer.id}
                      what={`${CONTACTS[kind].label.toLowerCase()} ${contact.shown}`}
                      shown={contact.shown}
                      wanted={{ field: 'CONTACT', contactId: contact.id }}
                    />
                  )}
                  {contact.primary && own.length > 1 ? <span className="cl-muted">Used first</span> : null}
                </span>
                {mayChange ? <ContactActions customer={customer} contact={contact} alone={own.length === 1} /> : null}
              </li>
            ))}
          </Ways>
        )
      })}
      {mayChange ? (
        <Button
          className="cl-after"
          onClick={() => {
            setAdding(true)
          }}
        >
          Add contact
        </Button>
      ) : null}
    </>
  )
}

function Ways({ title, children }: { title: string; children: ReactNode }) {
  const id = useId()
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      <ul className="cl-ways">{children}</ul>
    </section>
  )
}

function Shown({ customer }: { customer: Customer }) {
  const { params } = useAddress()
  const { count } = useFormats()
  const takeOver = useTakeOver(customer.id)
  const may = useMay()
  const { accounts } = customer
  const [only] = accounts
  const tab = params.get('tab')
  return (
    <>
      <PageHeader title={customer.name}>
        <p className="cl-under-title">
          <StatusTag state={customer.state} states={STATES} />
          <span className="cl-muted">{accounts.length > 1 ? `${count(accounts.length)} accounts` : (only?.number ?? 'No account')}</span>
        </p>
      </PageHeader>
      <PageTabs label="About this customer" tabs={TABS.filter(({ name }) => (name !== 'balances' || may.seeBalances) && (name !== 'usage' || may.seeUsage))} />
      {tab === 'accounts' ? (
        <Accounts customer={customer} mayWrite={may.write} onChanged={() => takeOver()} />
      ) : tab === 'balances' && may.seeBalances ? (
        <AccountBalances customer={customer} />
      ) : tab === 'usage' && may.seeUsage ? (
        <AccountUsage customer={customer} />
      ) : tab === 'contacts' ? (
        <Contacts customer={customer} />
      ) : (
        <Overview customer={customer} />
      )}
    </>
  )
}

export function CustomerPage() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useReadCustomer<Customer, Error>(id)
  if (data) return <Shown key={data.id} customer={data} />
  return error ? (
    <StateView kind="error" title="This customer could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the customer" />
  )
}
