import type {
  DiscardState,
  Gap,
  SuspenseFixIdentifierKind,
  SuspenseItem,
  SuspenseItemState,
  SuspenseReason,
  UsageFile,
  UsageFileRejectReason,
  UsageFileState,
  UsageSource,
} from '../generated/mediation'
import type { Part, StateMap } from '../ui'
import { groupName, measureOfGroup } from '../usage/words'

export const FILE_STATES: Record<UsageFileState, StateMap[string]> = {
  RECEIVED: { word: 'Waits', tone: 'waiting' },
  PROCESSING: { word: 'Being read', tone: 'waiting' },
  DONE: { word: 'Read', tone: 'good' },
  REJECTED: { word: 'Refused', tone: 'danger' },
}

export const REFUSED: Record<UsageFileRejectReason, string> = {
  FILE_HEADER_INVALID: 'The first line does not say which source and number the file has.',
  FILE_FORMAT_WRONG: 'The file is in another format than its source sends.',
  FILE_SOURCE_WRONG: 'The file belongs to another source.',
  FILE_LINE_INVALID: 'A line cannot be read.',
  FILE_LINE_TOO_LONG: 'A line is too long.',
  FILE_NOT_UTF8: 'The file is not written in UTF-8.',
  FILE_TRAILER_MISSING: 'The last line with the totals is missing, so the file is cut off.',
  FILE_TRAILER_MISMATCH: 'The totals in the last line do not match the records.',
  FILE_LINE_AFTER_TRAILER: 'There are lines after the totals.',
}

export const SOURCE_STATES: StateMap = {
  SILENT: { word: 'Silent', tone: 'danger' },
  ON_TIME: { word: 'On time', tone: 'good' },
  NEW: { word: 'No file yet', tone: 'waiting' },
  OFF: { word: 'Switched off', tone: 'quiet' },
}

export const SUSPENSE_REASONS: Record<SuspenseReason, { word: string; text: string }> = {
  UNKNOWN_IDENTIFIER: { word: 'Unknown line', text: 'No line has this identifier. A new line is tried again every hour for two days.' },
  NO_OWNER_AT_TIME: { word: 'Nobody had the line then', text: 'The line exists, but nobody had it when it was used.' },
  UNKNOWN_RATING_GROUP: { word: 'Unknown service', text: 'There is no service with this rating group.' },
  FUTURE_EVENT: { word: 'From the future', text: 'The start is later than now. The clock of the source may be wrong.' },
  TOO_OLD: { word: 'Too old', text: 'The use is older than usage may be.' },
  BAD_VALUE: { word: 'Value not allowed', text: 'A field of the record cannot be used as it is.' },
  CONFLICT: { word: 'Sent twice, different', text: 'A record with the same name was accepted before with other values. The first one counts.' },
}

export const SUSPENSE_STATES: Record<SuspenseItemState, StateMap[string]> = {
  OPEN: { word: 'Waits', tone: 'warn' },
  DISCARD_ASKED: { word: 'Discard asked', tone: 'waiting' },
  REPROCESSED: { word: 'Solved', tone: 'good' },
  DISCARDED: { word: 'Discarded', tone: 'quiet' },
}

export const DISCARD_STATES: Record<DiscardState, StateMap[string]> = {
  OPEN: { word: 'Waits for approval', tone: 'waiting' },
  APPROVED: { word: 'Approved', tone: 'good' },
  REJECTED: { word: 'Rejected', tone: 'danger' },
  EXPIRED: { word: 'Too late', tone: 'quiet' },
}

export const IDENTIFIERS: Record<SuspenseFixIdentifierKind, string> = { SUPI: 'SIM card (SUPI)', MSISDN: 'Phone number', ACCESS_REF: 'Fixed line' }

export const choicesOf = (states: Record<string, { word: string }>) => Object.entries(states).map(([value, { word }]) => ({ value, label: word }))

export const nameOfReason = (name: string) => (SUSPENSE_REASONS as Record<string, { word: string } | undefined>)[name]?.word ?? name

export const countsOf = ({ accepted, duplicate, suspended, rejected }: UsageFile): Part[] => [
  { word: 'accepted', count: accepted, tone: 'good' },
  { word: 'duplicate', count: duplicate, tone: 'quiet' },
  { word: 'in suspense', count: suspended, tone: 'warn' },
  { word: 'refused', count: rejected, tone: 'danger' },
]

export const isMoving = ({ state }: UsageFile) => state === 'RECEIVED' || state === 'PROCESSING'

export const gapsOf = (gaps: Gap[]) => gaps.map(({ from, to }) => (from === to ? String(from) : `${String(from)} to ${String(to)}`)).join(', ')

export function stateOfSource({ active, silent, lastFileAt }: UsageSource) {
  if (!active) return 'OFF'
  if (silent) return 'SILENT'
  return lastFileAt ? 'ON_TIME' : 'NEW'
}

const HOUR = 60
const DAY = 24 * HOUR

export function everyText(minutes: number) {
  if (minutes % DAY === 0) return minutes === DAY ? 'Every day' : `Every ${String(minutes / DAY)} days`
  if (minutes % HOUR === 0) return minutes === HOUR ? 'Every hour' : `Every ${String(minutes / HOUR)} hours`
  return `Every ${String(minutes)} minutes`
}

const isNumber = (text: string) => /^\d{1,15}$/.test(text)

export const serviceOf = ({ ratingGroup }: SuspenseItem) => (isNumber(ratingGroup) ? groupName(Number(ratingGroup)) : ratingGroup)

export function amountOf({ units, ratingGroup }: SuspenseItem, about: (units: number, measure: ReturnType<typeof measureOfGroup>) => string) {
  const known = isNumber(ratingGroup) && groupName(Number(ratingGroup)) !== `Rating group ${String(Number(ratingGroup))}`
  return isNumber(units) && known ? about(Number(units), measureOfGroup(Number(ratingGroup))) : units
}
