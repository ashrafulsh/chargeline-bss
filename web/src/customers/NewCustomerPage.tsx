import { useQueryClient } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { oncePerContent, RequestFailed } from '../api/request'
import {
  createCustomer,
  getListCustomersQueryKey,
  type AccountKind,
  type CustomerKind,
  type CustomerMatch,
  type CustomerSegment,
  type NewCustomer,
} from '../generated/commerce'
import { Checkbox, FormField, FormPage, LeaveGuard, OneOf, PageHeader, StatusTag, useFormValue } from '../ui'
import { AccountKindField, CustomerFields, EmailField, PhoneField, PostalFields, TermsFields } from './fields'
import { choicesOf, contactsOf, KINDS, placed, STATES, termsOf, type ContactFields, type Terms } from './words'

interface Typed extends ContactFields {
  kind: CustomerKind
  name: string
  segment?: CustomerSegment
  birthDate?: string
  documentNumber?: string
  parentId?: string
  account: Terms & { kind: AccountKind | 'LATER' }
  knownAnyway?: Record<string, boolean>
}

const FIRST = { kind: 'INDIVIDUAL' as const, segment: 'CONSUMER' as const, account: { kind: 'POSTPAID' as const, cycleDay: '1' } }

function Who() {
  return (
    <>
      <FormField name="kind" label="Kind">
        <OneOf label="Kind" choices={choicesOf(KINDS)} />
      </FormField>
      <CustomerFields kind={useFormValue<CustomerKind>(['kind'])} />
    </>
  )
}

function Money() {
  const customer = useFormValue<CustomerKind>(['kind'])
  const birthDate = useFormValue<string>(['birthDate'])
  const kind = useFormValue<AccountKind | 'LATER'>(['account', 'kind'])
  return (
    <>
      <AccountKindField later path={['account']} person={customer === 'INDIVIDUAL' ? { birthDate } : undefined} />
      {kind && kind !== 'LATER' ? <TermsFields kind={kind} path={['account']} /> : null}
    </>
  )
}

function Known({ matches, of }: { matches: CustomerMatch[]; of: string }) {
  return (
    <section aria-label="Customers who look the same">
      <ul className="cl-faults">
        {matches.map(({ id, name, state, by }) => (
          <li key={id} className="cl-fault">
            <Link to={`/console/customers/${id}`} target="_blank">
              {name}
            </Link>
            <StatusTag state={state} states={STATES} />
            <span className="cl-muted">Has the same {by === 'EMAIL' ? 'email address' : 'document number'}.</span>
          </li>
        ))}
      </ul>
      <FormField name={['knownAnyway', of]} label="Is this somebody else?" tick>
        <Checkbox>Yes, create another customer</Checkbox>
      </FormField>
    </section>
  )
}

function bodyOf({ kind, name, segment, birthDate, documentNumber, parentId, account, ...contacts }: Typed): NewCustomer {
  return {
    kind,
    name: name.trim(),
    segment: kind === 'ORGANISATION' ? 'BUSINESS' : (segment ?? 'CONSUMER'),
    ...(kind === 'INDIVIDUAL' && birthDate ? { birthDate } : {}),
    ...(documentNumber?.trim() ? { documentNumber: documentNumber.trim() } : {}),
    ...(kind === 'ORGANISATION' && parentId ? { parentId } : {}),
    contacts: contactsOf(contacts),
    ...(account.kind === 'LATER' ? {} : { account: { kind: account.kind, ...termsOf(account.kind, account) } }),
  }
}

function sameAs({ contacts, documentNumber }: NewCustomer) {
  return JSON.stringify([contacts.filter(({ kind }) => kind === 'EMAIL'), documentNumber])
}

export function NewCustomerPage() {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [once] = useState(oncePerContent)
  const [known, setKnown] = useState<{ matches: CustomerMatch[]; of: string }>()
  const created = useRef(false)

  async function create(typed: Typed) {
    const wanted = bodyOf(typed)
    const customer = typed.knownAnyway?.[sameAs(wanted)] ? { ...wanted, knownAnyway: true } : wanted
    try {
      const { id } = await createCustomer(customer, once(customer))
      created.current = true
      void client.invalidateQueries({ queryKey: getListCustomersQueryKey() })
      await navigate(`/console/customers/${id}`)
    } catch (thrown) {
      if (!(thrown instanceof RequestFailed)) throw thrown
      setKnown(thrown.matches ? { matches: thrown.matches, of: sameAs(wanted) } : undefined)
      throw placed(thrown, wanted.contacts)
    }
  }

  return (
    <>
      <PageHeader title="New customer" />
      <FormPage<Typed>
        submit="Create customer"
        saved=""
        failureTitle="The customer was not created"
        initial={FIRST}
        onSave={create}
        beside={({ changed }) => (changed ? <LeaveGuard staysOn={() => created.current} /> : null)}
        steps={[
          { title: 'Customer', names: ['kind', 'name', 'segment', 'birthDate', 'documentNumber', 'parentId'], fields: <Who /> },
          {
            title: 'Contact',
            names: ['email', 'phone', 'address'],
            fields: (
              <>
                <EmailField />
                <PhoneField />
                <PostalFields />
              </>
            ),
          },
          {
            title: 'Account',
            names: ['account', 'knownAnyway'],
            fields: (
              <>
                {known ? <Known {...known} /> : null}
                <Money />
              </>
            ),
          },
        ]}
      />
    </>
  )
}
