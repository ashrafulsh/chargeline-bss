import type { ReactNode } from 'react'
import {
  useListOfferings,
  useListTaxCategories,
  type OfferingPage,
  type OfferingTerms,
  type OfferingVersion,
  type RatingGroup,
  type TaxCategory,
} from '../generated/commerce'
import { Checkbox, ChoiceList, FormField, FormPage, FormRows, Input, instantOf, QuantityInput, Select, useFormats, useFormValue, wallTime } from '../ui'
import { CHANNELS, GROUPS, measureOf, SECTIONS, SEGMENTS, SPEEDS } from './offers'
import { Part } from './Part'

type Fields = Omit<OfferingTerms, 'sellableFrom' | 'monthlyPrice' | 'oneTimePrice'> & {
  sellableFrom?: string
  monthlyPrice?: { amount?: string; taxCategory?: string }
  oneTimePrice?: { amount?: string; taxCategory?: string }
}

type FixedName = 'monthlyPrice' | 'oneTimePrice'

interface TermsFormProps {
  version: OfferingVersion
  zone: string
  onSave: (terms: OfferingTerms) => Promise<unknown>
  onLoadNewer: () => Promise<OfferingVersion>
  beside: (state: { changed: boolean; goTo: (pointer: string) => void }) => ReactNode
}

const [BASICS, SOLD, PRICES, ALLOWANCES] = SECTIONS
const MOST_OFFERS = 100
const percent = new Intl.NumberFormat('en-GB', { style: 'percent', maximumFractionDigits: 2 })

function choicesOf(words: Record<string, { label: string; text: string }>) {
  return Object.entries(words).map(([value, word]) => ({ value, ...word }))
}

const CHANNEL_CHOICES = choicesOf(CHANNELS)
const SEGMENT_CHOICES = choicesOf(SEGMENTS)
const SPEED_CHOICES = Object.entries(SPEEDS).map(([value, label]) => ({ value, label }))
const GROUP_CHOICES = Object.entries(GROUPS).map(([group, { label }]) => ({ value: Number(group), label }))

function fieldsOf({ terms: { sellableFrom, ...terms } }: OfferingVersion, zone: string): Fields {
  return { ...terms, ...(sellableFrom ? { sellableFrom: wallTime(sellableFrom, zone) } : {}) }
}

function termsOf({ sellableFrom: start, monthlyPrice, oneTimePrice, ...fields }: Fields, before: OfferingTerms, zone: string): OfferingTerms {
  const fixed = (name: FixedName, price: Fields[FixedName]) =>
    price?.amount?.trim() ? { [name]: { amount: price.amount.trim(), taxCategory: price.taxCategory ?? '' } } : {}
  const kept = before.sellableFrom && wallTime(before.sellableFrom, zone) === start ? before.sellableFrom : undefined
  return {
    ...fields,
    ...(start ? { sellableFrom: kept ?? instantOf(start, zone) } : {}),
    ...fixed('monthlyPrice', monthlyPrice),
    ...fixed('oneTimePrice', oneTimePrice),
    usagePrices: fields.usagePrices.map((price) => ({
      ...price,
      amount: price.amount.trim(),
      minimumUnits: price.minimumUnits ?? 0,
      taxCategory: price.taxCategory ?? '',
    })),
  }
}

function checkUnits(value: unknown) {
  return Number.isSafeInteger(value) ? undefined : 'Write a whole number of units.'
}

function checkLeast(value: unknown) {
  return value === undefined || value === null ? undefined : checkUnits(value)
}

function checkGroup(value: unknown) {
  return value ? undefined : 'Choose what is priced.'
}

function TaxField({ name }: { name: (string | number)[] }) {
  const { data } = useListTaxCategories<TaxCategory[], Error>()
  return (
    <FormField name={name} label="Tax category">
      <Select options={(data ?? []).map(({ code, displayRate }) => ({ value: code, label: `${code}, ${percent.format(Number(displayRate))}` }))} />
    </FormField>
  )
}

function FixedPriceFields({ name, label, version }: { name: FixedName; label: string; version: OfferingVersion }) {
  const { price } = useFormats()
  const amount = useFormValue<string>([name, 'amount'])
  const category = useFormValue<string>([name, 'taxCategory'])
  const { currency, terms, [name]: saved } = version
  const known = saved && amount === saved.net && category === terms[name]?.taxCategory
  const hint = !amount?.trim() ? 'Empty means no such price.' : known ? `${price(saved.gross, currency)} with tax` : 'Save to see it with tax.'
  return (
    <div className="cl-row">
      <FormField name={[name, 'amount']} label={label} hint={hint}>
        <Input inputMode="decimal" suffix={currency} />
      </FormField>
      <TaxField name={[name, 'taxCategory']} />
    </div>
  )
}

function UsageFields({ row, currency }: { row: number; currency: string }) {
  const group = useFormValue<RatingGroup>(['usagePrices', row, 'ratingGroup'])
  const measure = measureOf(group ? [group] : [])
  return (
    <>
      <FormField name={[row, 'ratingGroup']} label="What" check={checkGroup}>
        <Select options={GROUP_CHOICES} />
      </FormField>
      <FormField name={[row, 'amount']} label="Price">
        <Input inputMode="decimal" suffix={currency} />
      </FormField>
      <FormField name={[row, 'stepUnits']} label="For each started" check={checkUnits}>
        <QuantityInput label="For each started" measure={measure} />
      </FormField>
      <FormField name={[row, 'minimumUnits']} label="At least" check={checkLeast}>
        <QuantityInput label="At least" measure={measure} />
      </FormField>
      <TaxField name={[row, 'taxCategory']} />
    </>
  )
}

function AllowanceFields({ row }: { row: number }) {
  const groups = useFormValue<RatingGroup[]>(['allowances', row, 'ratingGroups'])
  return (
    <>
      <FormField name={[row, 'ratingGroups']} label="What">
        <Select mode="multiple" options={GROUP_CHOICES} />
      </FormField>
      <FormField name={[row, 'amount']} label="Amount" check={checkUnits}>
        <QuantityInput label="Amount" measure={measureOf(groups)} />
      </FormField>
      <FormField name={[row, 'shareable']} label="Shared" tick>
        <Checkbox>Other lines may use it</Checkbox>
      </FormField>
      <FormField name={[row, 'stopWhenEmpty']} label="When empty" tick>
        <Checkbox>Stop the usage</Checkbox>
      </FormField>
    </>
  )
}

export function TermsForm({ version, zone, onSave, onLoadNewer, beside }: TermsFormProps) {
  const { code, currency, kind, terms } = version
  const { data: known } = useListOfferings<OfferingPage, Error>({ state: 'PUBLISHED', limit: MOST_OFFERS })
  const others = (known?.items ?? []).filter((offer) => offer.code !== code).map((offer) => ({ value: offer.code, label: `${offer.code}, ${offer.name}` }))
  return (
    <FormPage<Fields>
      wide
      submit="Save draft"
      saved="Draft saved."
      initial={fieldsOf(version, zone)}
      onSave={(fields) => onSave(termsOf(fields, terms, zone))}
      onLoadNewer={async () => fieldsOf(await onLoadNewer(), zone)}
      beside={beside}
    >
      <Part title={BASICS}>
        <FormField name="name" label="Name">
          <Input maxLength={80} />
        </FormField>
        <FormField name="description" label="Description">
          <Input.TextArea rows={2} maxLength={500} />
        </FormField>
        <FormField name="speedProfile" label="Speed">
          <Select allowClear={kind === 'ADDON'} options={SPEED_CHOICES} />
        </FormField>
        <FormField name="sellableFrom" label="Sold from" hint={`Empty means from the moment of publishing. Time zone: ${zone}.`}>
          <Input type="datetime-local" />
        </FormField>
      </Part>
      <Part title={SOLD}>
        <FormField name="channels" label="Sold through">
          <ChoiceList label="Sold through" choices={CHANNEL_CHOICES} />
        </FormField>
        <FormField name="segments" label="Sold to">
          <ChoiceList label="Sold to" choices={SEGMENT_CHOICES} />
        </FormField>
        <FormField name="requiresCodes" label="Needs one of" hint="The customer must have one of these offers. Empty means no condition.">
          <Select mode="tags" options={others} />
        </FormField>
      </Part>
      <Part title={PRICES}>
        <p className="cl-muted">All prices are net. A price of 0 means free.</p>
        <FixedPriceFields name="monthlyPrice" label="A month" version={version} />
        <FixedPriceFields name="oneTimePrice" label="Once" version={version} />
        <FormRows name="usagePrices" label="Usage price" add="Add a usage price" blank={{ amount: '', minimumUnits: 0 }}>
          {(row) => <UsageFields row={row} currency={currency} />}
        </FormRows>
      </Part>
      <Part title={ALLOWANCES}>
        <FormRows name="allowances" label="Allowance" add="Add an allowance" blank={{ ratingGroups: [], shareable: false, stopWhenEmpty: false }}>
          {(row) => <AllowanceFields row={row} />}
        </FormRows>
      </Part>
    </FormPage>
  )
}
