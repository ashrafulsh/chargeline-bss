import { useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router'
import { useListCustomers, type AccountKind, type CustomerKind, type CustomerPage, type ParentCustomer } from '../generated/commerce'
import { usePerson } from '../session/person'
import { FormField, Input, LeaveGuard, OneOf, Select, useFormValue, wallTime } from '../ui'
import {
  ACCOUNTS,
  addressOf,
  BUYS_AS,
  checkBirthDate,
  checkCycleDay,
  checkDocument,
  checkEmail,
  checkLimit,
  checkName,
  checkPhone,
  checkRaise,
  checkTerms,
  choicesOf,
  isAdult,
  optionsOf,
  RISKS,
  USUAL_LIMIT,
  type AddressFields,
} from './words'

const DAY = 10
const SETTLE_MILLIS = 300

export function useToday() {
  const { tenant } = usePerson()
  return wallTime(new Date().toISOString(), tenant?.zone ?? 'UTC').slice(0, DAY)
}

export function StaysHere() {
  const { pathname, search } = useLocation()
  return <LeaveGuard staysOn={(next) => next.pathname === pathname && next.search === search} />
}

function ParentSelect({ known, id, value, onChange }: { known?: ParentCustomer | undefined; id?: string; value?: string; onChange?: (id?: string) => void }) {
  const [typed, setTyped] = useState('')
  const [opened, setOpened] = useState(false)
  const settling = useRef<ReturnType<typeof setTimeout>>(undefined)
  useEffect(
    () => () => {
      clearTimeout(settling.current)
    },
    [],
  )
  const { data, isFetching, error } = useListCustomers<CustomerPage, Error>(
    { kind: 'ORGANISATION', limit: 50, ...(typed ? { q: typed } : {}) },
    { query: { enabled: opened } },
  )
  const found = (data?.items ?? [])
    .filter(({ state }) => state === 'ACTIVE')
    .map((one) => ({ value: one.id, label: one.name }))
  const others = found.filter(({ value: one }, place) => one !== known?.id && found.findIndex((other) => other.value === one) === place)
  return (
    <Select
      {...(id === undefined ? {} : { id })}
      allowClear
      showSearch={{
        filterOption: false,
        onSearch: (text) => {
          clearTimeout(settling.current)
          settling.current = setTimeout(() => {
            setTyped(text.trim())
          }, SETTLE_MILLIS)
        },
      }}
      onOpenChange={setOpened}
      placeholder="None"
      loading={isFetching}
      value={value ?? null}
      options={known && !typed ? [{ value: known.id, label: known.name }, ...others] : others}
      notFoundContent={error ? error.message : isFetching ? 'Looking for organisations' : 'No active organisation begins like this.'}
      onChange={(chosen: string | null | undefined) => onChange?.(chosen ?? undefined)}
    />
  )
}

export function CustomerFields({ kind, parent, keeps = [] }: { kind: CustomerKind | undefined; parent?: ParentCustomer | undefined; keeps?: string[] }) {
  const today = useToday()
  const kept = (field: string) => (keeps.includes(field) ? ' One is stored. It stays unless you write another.' : '')
  return (
    <>
      <FormField name="name" label="Name" check={checkName}>
        <Input autoComplete="off" maxLength={240} />
      </FormField>
      {kind === 'INDIVIDUAL' ? (
        <>
          <FormField name="birthDate" label="Birth date" check={checkBirthDate(today)} hint={`Needed for a postpaid account.${kept('birthDate')}`}>
            <Input type="date" autoComplete="off" />
          </FormField>
          <FormField name="documentNumber" label="Number of an identity document" check={checkDocument} hint={kept('document')}>
            <Input autoComplete="off" spellCheck={false} />
          </FormField>
          <FormField name="segment" label="Buys as" check={(value) => (value ? undefined : 'Choose one.')}>
            <OneOf label="Buys as" choices={choicesOf(BUYS_AS)} />
          </FormField>
        </>
      ) : null}
      {kind === 'ORGANISATION' ? (
        <>
          <FormField name="documentNumber" label="Number in the company register" check={checkDocument} hint={kept('document')}>
            <Input autoComplete="off" spellCheck={false} />
          </FormField>
          <FormField name="parentId" label="Belongs to" hint="The organisation above this one, up to three levels.">
            <ParentSelect known={parent} />
          </FormField>
        </>
      ) : null}
    </>
  )
}

export function EmailField({ needed = false }: { needed?: boolean }) {
  return (
    <FormField name="email" label="Email address" check={(value) => (needed && !value ? 'Write an address.' : checkEmail(value))}>
      <Input type="email" autoComplete="off" spellCheck={false} />
    </FormField>
  )
}

export function PhoneField({ needed = false }: { needed?: boolean }) {
  return (
    <FormField name="phone" label="Phone number" check={(value) => (needed && !value ? 'Write a number.' : checkPhone(value))}>
      <Input type="tel" autoComplete="off" />
    </FormField>
  )
}

export function PostalFields({ needed = false }: { needed?: boolean }) {
  const begun = addressOf(useFormValue<AddressFields>(['address'])) !== undefined
  const check = (fault: string) => (value: unknown) => ((needed || begun) && !String(value ?? '').trim() ? fault : undefined)
  return (
    <div role="group" aria-label="Postal address">
      <FormField name={['address', 'line1']} label="Street and number" check={check('Write the street.')}>
        <Input autoComplete="off" maxLength={80} />
      </FormField>
      <FormField name={['address', 'line2']} label="More of the address">
        <Input autoComplete="off" maxLength={80} />
      </FormField>
      <div className="cl-row">
        <FormField name={['address', 'postalCode']} label="Postal code" check={check('Write the postal code.')}>
          <Input autoComplete="off" maxLength={12} />
        </FormField>
        <FormField name={['address', 'city']} label="City" check={check('Write the city.')}>
          <Input autoComplete="off" maxLength={60} />
        </FormField>
        <FormField
          name={['address', 'country']}
          label="Country, two letters"
          check={(value) => check('Write the country.')(value) ?? (!value || /^[a-z]{2}$/i.test(String(value).trim()) ? undefined : 'Two letters, such as DE.')}
        >
          <Input autoComplete="off" maxLength={2} />
        </FormField>
      </div>
    </div>
  )
}

export function TermsFields({ kind, path = [], limit }: { kind: AccountKind | undefined; path?: string[]; limit?: string | undefined }) {
  const { tenant, permissions } = usePerson()
  const mayRaise = permissions.includes('order.credit.release')
  const changing = limit !== undefined
  const hint = changing ? 'A new day counts from the end of the running period.' : 'In a shorter month it is the last day.'
  return (
    <>
      <FormField name={[...path, 'cycleDay']} label="Period begins on day" check={checkCycleDay} hint={hint}>
        <Input inputMode="numeric" autoComplete="off" maxLength={2} />
      </FormField>
      {kind === 'POSTPAID' ? (
        <>
          <FormField
            name={[...path, 'paymentTermsDays']}
            label="Days to pay a bill"
            check={(value) => (changing && (value === undefined || value === '') ? 'Give 0 to 60 days.' : checkTerms(value))}
            hint={changing ? undefined : 'Empty means 14, and 30 for a business.'}
          >
            <Input inputMode="numeric" autoComplete="off" maxLength={2} />
          </FormField>
          <FormField
            name={[...path, 'creditLimit']}
            label="Credit limit"
            check={(value) => (changing && !value ? 'Write an amount such as 200.00.' : (checkLimit(value) ?? (mayRaise ? undefined : checkRaise(value, limit ?? USUAL_LIMIT))))}
            hint={[changing ? '' : 'Empty means 200.00.', mayRaise ? '' : 'Only a supervisor can raise it.'].filter(Boolean).join(' ') || undefined}
          >
            <Input inputMode="decimal" autoComplete="off" suffix={tenant?.currency} />
          </FormField>
        </>
      ) : null}
      {changing ? (
        <>
          <FormField name="segment" label="Buys as">
            <Select options={optionsOf(BUYS_AS)} />
          </FormField>
          <FormField name="risk" label="Risk">
            <Select options={optionsOf(RISKS)} />
          </FormField>
        </>
      ) : null}
    </>
  )
}

export function AccountKindField({
  path = [],
  later = false,
  person,
}: {
  path?: string[]
  later?: boolean
  person?: { birthDate: string | undefined } | undefined
}) {
  const today = useToday()
  const choices = [...choicesOf(ACCOUNTS), ...(later ? [{ value: 'LATER', label: 'None yet', text: 'Open an account when the customer orders.' }] : [])]
  const check = (value: unknown) => {
    if (!value) return 'Choose one.'
    if (value !== 'POSTPAID' || !person || isAdult(person.birthDate, today)) return undefined
    return 'A person needs a birth date that is at least 18 years ago. Add it in the first step, or choose prepaid.'
  }
  return (
    <FormField name={[...path, 'kind']} label="Account" check={check}>
      <OneOf label="Account" choices={choices} />
    </FormField>
  )
}
