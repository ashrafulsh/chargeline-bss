import type { CustomerSegment, OfferingKind, OfferingTerms, OfferingVersion, RatingGroup, SaleState, SalesChannel, VersionState } from '../generated/commerce'
import { type Measure, type StateMap, type useFormats } from '../ui'

export const KINDS: Record<OfferingKind, { label: string; text: string }> = {
  POSTPAID: { label: 'Postpaid', text: 'A mobile line that is billed after each month.' },
  PREPAID: { label: 'Prepaid', text: 'A mobile line that is paid from a balance.' },
  ADDON: { label: 'Add-on', text: 'An extra for a line that already has an offer.' },
  BROADBAND: { label: 'Broadband', text: 'A fixed line at an address.' },
}

export const GROUPS: Record<RatingGroup, { label: string; measure: Measure }> = {
  10: { label: 'Home data', measure: 'BYTE' },
  20: { label: 'Roaming data', measure: 'BYTE' },
  30: { label: 'Calls', measure: 'SECOND' },
  40: { label: 'Text messages', measure: 'MESSAGE' },
  50: { label: 'Fixed data', measure: 'BYTE' },
  90: { label: 'Zero-rated data', measure: 'BYTE' },
}

export const CHANNELS: Record<SalesChannel, { label: string; text: string }> = {
  STAFF: { label: 'Staff', text: 'Agents order it for a customer.' },
  SELF_CARE: { label: 'Self-care', text: 'Subscribers order it themselves.' },
  PARTNER: { label: 'Partners', text: 'Shops order it through the partner interface.' },
}

export const SEGMENTS: Record<CustomerSegment, { label: string; text: string }> = {
  CONSUMER: { label: 'Consumers', text: 'Private people. Prices are shown to them with tax.' },
  BUSINESS: { label: 'Businesses', text: 'Companies. Prices are shown to them net.' },
}

export const SPEEDS: Record<string, string> = {
  'MB-50': 'Mobile, up to 50 Mbit/s',
  'MB-100': 'Mobile, up to 100 Mbit/s',
  'MB-300': 'Mobile, up to 300 Mbit/s',
  'FB-250': 'Fixed, up to 250 Mbit/s',
}

export const STATES: StateMap = {
  ON_SALE: { word: 'On sale', tone: 'good' },
  PLANNED: { word: 'Planned', tone: 'waiting' },
  ENDED: { word: 'Ended', tone: 'quiet' },
  DRAFT: { word: 'Draft', tone: 'quiet' },
  RETIRED: { word: 'Retired', tone: 'quiet' },
}

export const SECTIONS = ['Basics', 'Where it is sold', 'Prices', 'Allowances'] as const

interface Words {
  section: (typeof SECTIONS)[number]
  label: string
  text: string
}

export function stateOf({ state, sale }: { state: VersionState; sale?: SaleState }) {
  return state === 'PUBLISHED' ? (sale ?? state) : state
}

export function nameOf({ name, number }: { name: string; number: number }) {
  return `${name}, version ${String(number)}`
}

export function measureOf(groups: readonly RatingGroup[] | undefined) {
  const [first] = groups ?? []
  return first === undefined ? 'BYTE' : GROUPS[first].measure
}

export function wordsOf({ terms, currency, ...version }: OfferingVersion, { price, quantity, moment }: ReturnType<typeof useFormats>): Words[] {
  const fixed = (label: string, of: OfferingTerms['monthlyPrice'], taxed: OfferingVersion['monthlyPrice']): Words[] =>
    of && taxed
      ? [{ section: 'Prices', label, text: `${price(taxed.net, currency)} net, ${price(taxed.gross, currency)} with tax, category ${of.taxCategory}` }]
      : []
  const from = terms.sellableFrom ? [`from ${moment(terms.sellableFrom)}`] : []
  const to = version.sellableTo ? [`until ${moment(version.sellableTo)}`] : []
  return [
    { section: 'Basics', label: 'Name', text: terms.name },
    { section: 'Basics', label: 'Description', text: terms.description },
    { section: 'Basics', label: 'Speed', text: terms.speedProfile ? (SPEEDS[terms.speedProfile] ?? terms.speedProfile) : '' },
    { section: 'Basics', label: 'Sold', text: [...from, ...to].join(' ') },
    { section: 'Where it is sold', label: 'Sold through', text: terms.channels.map((channel) => CHANNELS[channel].label).join(', ') },
    { section: 'Where it is sold', label: 'Sold to', text: terms.segments.map((segment) => SEGMENTS[segment].label).join(', ') },
    { section: 'Where it is sold', label: 'Needs one of', text: terms.requiresCodes.join(', ') },
    ...fixed('A month', terms.monthlyPrice, version.monthlyPrice),
    ...fixed('Once', terms.oneTimePrice, version.oneTimePrice),
    ...terms.usagePrices.map(({ ratingGroup, amount, stepUnits, minimumUnits, taxCategory }): Words => {
      const { label, measure } = GROUPS[ratingGroup]
      const least = minimumUnits > 0 ? `, at least ${quantity(minimumUnits, measure)}` : ''
      return {
        section: 'Prices',
        label,
        text: `${price(amount, currency)} for each ${measure === 'MESSAGE' && stepUnits === 1 ? 'message' : `started ${quantity(stepUnits, measure)}`}${least}, net, category ${taxCategory}`,
      }
    }),
    ...terms.allowances.map(({ ratingGroups, amount, shareable, stopWhenEmpty }): Words => ({
      section: 'Allowances',
      label: ratingGroups.map((group) => GROUPS[group].label).join(', '),
      text: [quantity(amount, measureOf(ratingGroups)), ...(shareable ? ['can be shared'] : []), ...(stopWhenEmpty ? ['stops when empty'] : [])].join(', '),
    })),
  ].filter(({ text }) => text) as Words[]
}

export function differences(before: Words[], after: Words[]) {
  const flat = (words: Words[]) => {
    const found: Record<string, string> = {}
    for (const { section, label, text } of words) {
      const base = section === 'Allowances' ? `Allowance: ${label}` : label
      let name = base
      for (let copy = 2; name in found; copy++) name = `${base} (${String(copy)})`
      found[name] = text
    }
    return found
  }
  const [old, now] = [flat(before), flat(after)]
  const differing = (one: Record<string, string>, other: Record<string, string>) =>
    Object.fromEntries(Object.entries(one).filter(([name, text]) => other[name] !== text))
  return { before: differing(old, now), after: differing(now, old) }
}

const PLACES: Record<string, string> = {
  name: 'Name',
  description: 'Description',
  speedProfile: 'Speed',
  sellableFrom: 'Sold from',
  channels: 'Sold through',
  segments: 'Sold to',
  requiresCodes: 'Needs one of',
  monthlyPrice: 'A month',
  oneTimePrice: 'Once',
  usagePrices: 'Usage price',
  allowances: 'Allowance',
}

export function placeOf(pointer: string) {
  const [, field = '', row] = pointer.split('/')
  const label = PLACES[field] ?? field
  return row !== undefined && /^\d+$/.test(row) ? `${label} ${String(Number(row) + 1)}` : label
}

export function fieldOf(pointer: string) {
  if (/^\/allowances\/\d+$/.test(pointer)) return `${pointer}/ratingGroups`
  return /^\/(monthly|oneTime)Price$/.test(pointer) ? `${pointer}/amount` : pointer
}
