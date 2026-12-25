import type {
  Account,
  AccountKind,
  AccountState,
  ContactKind,
  CustomerKind,
  CustomerSegment,
  NewContact,
  PostalAddress,
  RevealReason,
  ErasureReason,
  Risk,
} from '../generated/commerce'
import type { Failure, StateMap } from '../ui'

export const KINDS: Record<CustomerKind, { label: string; text: string }> = {
  INDIVIDUAL: { label: 'Person', text: 'One human being, also when the line is for work.' },
  ORGANISATION: { label: 'Organisation', text: 'A company, a club or an office. It can belong to another one.' },
}

export const BUYS_AS: Record<CustomerSegment, { label: string; text: string }> = {
  CONSUMER: { label: 'Consumer', text: 'Gets consumer offers, with tax in every price.' },
  BUSINESS: { label: 'Business', text: 'Gets business offers, with net prices.' },
}

export const ACCOUNTS: Record<AccountKind, { label: string; text: string }> = {
  POSTPAID: { label: 'Postpaid', text: 'Gets a bill after each period.' },
  PREPAID: { label: 'Prepaid', text: 'Pays from a balance that is filled first.' },
}

export const CONTACTS: Record<ContactKind, { label: string; plural: string }> = {
  EMAIL: { label: 'Email address', plural: 'Email addresses' },
  PHONE: { label: 'Phone number', plural: 'Phone numbers' },
  ADDRESS: { label: 'Postal address', plural: 'Postal addresses' },
}

export const RISKS: Record<Risk, string> = { LOW: 'Low', MEDIUM: 'Medium', HIGH: 'High' }

export const STATES: StateMap = {
  ACTIVE: { word: 'Active', tone: 'good' },
  CLOSED: { word: 'Closed', tone: 'quiet' },
}

export const ACCOUNT_STATES: Record<AccountState, StateMap[string]> = {
  OPEN: { word: 'Open', tone: 'good' },
  FINAL_BILLING: { word: 'Final billing', tone: 'waiting' },
  CLOSED: { word: 'Closed', tone: 'quiet' },
}

export const REVEAL_REASONS: Record<RevealReason, string> = {
  IDENTITY_CHECK: 'Identity check',
  CUSTOMER_ASKED: 'The customer asked for it',
  DELIVERY_PROBLEM: 'Delivery problem',
  LEGAL_REQUEST: 'Legal request',
}

export const ERASURE_REASONS: Record<ErasureReason, string> = {
  CUSTOMER_ASKED: 'The customer asked for it',
  RETENTION_ENDED: 'Retention time ended',
  LEGAL_REQUEST: 'Legal request',
}

export const optionsOf = (words: Record<string, string | { label: string }>) =>
  Object.entries(words).map(([value, word]) => ({ value, label: typeof word === 'string' ? word : word.label }))

export const choicesOf = (words: Record<string, { label: string; text: string }>) => Object.entries(words).map(([value, word]) => ({ value, ...word }))

const EMAIL = /^[\p{L}\p{N}.!#$%&'*+/=?^_`{|}~-]{1,64}@(?:[\p{L}\p{N}-]{1,63}\.)+\p{L}{2,63}$/u
const PHONE = /^\+[1-9]\d{6,14}$/
const LONGEST_EMAIL = 254
const FULL_AGE = 18
const MOST_TERMS = 60

const textOf = (value: unknown) => (typeof value === 'string' ? value.trim() : '')

export function isEmail(value: string) {
  return value.length <= LONGEST_EMAIL && EMAIL.test(value)
}

export function checkEmail(value: unknown) {
  const text = textOf(value)
  return !text || isEmail(text) ? undefined : 'Write the whole address, such as name@example.com.'
}

export function checkPhone(value: unknown) {
  const text = textOf(value).replace(/[ ()-]/g, '')
  return !text || PHONE.test(text) ? undefined : 'Begin with + and the country, such as +999 555 0100.'
}

export function checkName(value: unknown) {
  return textOf(value) ? undefined : 'Give the customer a name.'
}

export function checkDocument(value: unknown) {
  const text = textOf(value).replace(/[ ./-]/g, '')
  return !textOf(value) || /^[A-Z0-9]{3,40}$/i.test(text) ? undefined : 'Use 3 to 40 letters and digits.'
}

export function checkBirthDate(today: string) {
  return (value: unknown) => {
    const date = textOf(value)
    return !date || (date >= '1900-01-01' && date <= today) ? undefined : 'A birth date is between 1900 and today.'
  }
}

export function isAdult(birthDate: string | undefined, today: string) {
  if (!birthDate) return false
  return `${String(Number(birthDate.slice(0, 4)) + FULL_AGE)}${birthDate.slice(4).replace('-02-29', '-02-28')}` <= today
}

function isWhole(value: unknown, least: number, most: number) {
  const text = String(value ?? '').trim()
  return /^\d+$/.test(text) && Number(text) >= least && Number(text) <= most
}

export function checkCycleDay(value: unknown) {
  return isWhole(value, 1, 31) ? undefined : 'Give a day from 1 to 31.'
}

export function checkTerms(value: unknown) {
  return value === undefined || value === '' || isWhole(value, 0, MOST_TERMS) ? undefined : 'Give 0 to 60 days.'
}

export function checkLimit(value: unknown) {
  return !textOf(value) || /^\d{1,9}(\.\d{1,2})?$/.test(textOf(value)) ? undefined : 'Write an amount such as 200.00.'
}

export const USUAL_LIMIT = '200.00'

export function checkRaise(value: unknown, limit: string) {
  return Number(textOf(value)) > Number(limit) ? `More than ${limit} needs a supervisor.` : undefined
}

export interface AddressFields {
  line1?: string
  line2?: string
  postalCode?: string
  city?: string
  country?: string
}

export function addressOf(fields: AddressFields | undefined): PostalAddress | undefined {
  const { line1, line2, postalCode, city, country } = fields ?? {}
  if (![line1, line2, postalCode, city, country].some(textOf)) return undefined
  return {
    lines: [line1, line2].map(textOf).filter(Boolean),
    postalCode: textOf(postalCode),
    city: textOf(city),
    country: textOf(country).toUpperCase(),
  }
}

export interface ContactFields {
  email?: string
  phone?: string
  address?: AddressFields
}

const PLACES: Record<ContactKind, string> = { EMAIL: '/email', PHONE: '/phone', ADDRESS: '/address/line1' }

export function contactsOf({ email, phone, address }: ContactFields): NewContact[] {
  const place = addressOf(address)
  return [
    ...(textOf(email) ? [{ kind: 'EMAIL' as const, value: textOf(email) }] : []),
    ...(textOf(phone) ? [{ kind: 'PHONE' as const, value: textOf(phone) }] : []),
    ...(place ? [{ kind: 'ADDRESS' as const, address: place }] : []),
  ]
}

function placeOf(pointer: string, contacts: NewContact[]) {
  const row = /^\/contacts\/(\d+)/.exec(pointer)?.[1]
  const contact = row === undefined ? undefined : contacts[Number(row)]
  return contact ? PLACES[contact.kind] : pointer
}

export function placed({ message, status, traceId, faults = [] }: Failure, contacts: NewContact[], from = (pointer: string) => pointer) {
  return Object.assign(new Error(message), {
    status,
    traceId,
    faults: faults.map(({ pointer, detail }) => ({ pointer: placeOf(from(pointer), contacts), detail })),
  })
}

export interface Terms {
  cycleDay: string
  paymentTermsDays?: string
  creditLimit?: string
}

export function termsOf(kind: AccountKind, { cycleDay, paymentTermsDays, creditLimit }: Terms) {
  return {
    cycleDay: Number(cycleDay),
    ...(kind === 'POSTPAID' && paymentTermsDays ? { paymentTermsDays: Number(paymentTermsDays) } : {}),
    ...(kind === 'POSTPAID' && creditLimit?.trim() ? { creditLimit: creditLimit.trim() } : {}),
  }
}

const ORDINAL = new Intl.PluralRules('en', { type: 'ordinal' })
const ENDINGS: Partial<Record<Intl.LDMLPluralRule, string>> = { one: 'st', two: 'nd', few: 'rd' }

function nth(day: number) {
  return `${String(day)}${ENDINGS[ORDINAL.select(day)] ?? 'th'}`
}

export function cycleOf({ cycleDay, nextCycleDay, nextCycleFrom }: Account, day: (date: string) => string) {
  const now = `On the ${nth(cycleDay)}`
  return nextCycleDay && nextCycleFrom ? `${now}, from ${day(nextCycleFrom)} on the ${nth(nextCycleDay)}` : now
}
