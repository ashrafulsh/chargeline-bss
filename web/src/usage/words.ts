import { GROUPS } from '../catalog/offers'
import type { ReratingJobFailure, ReratingState, SessionAbortReason, SessionAnomaly, SessionCallKind, SessionGrantResult, SessionNoticeReason, SessionNoticeState, SessionState, UnfundedReason, UsageSource } from '../generated/charging'
import type { Measure, StateMap } from '../ui'

export const SESSION_STATES: Record<SessionState, StateMap[string]> = {
  OPEN: { word: 'Running', tone: 'good' },
  RELEASED: { word: 'Ended', tone: 'quiet' },
  EXPIRED: { word: 'Never ended', tone: 'waiting' },
  ABORTED: { word: 'Stopped by us', tone: 'waiting' },
}

export const CALLS: Record<SessionCallKind, string> = { CREATE: 'Started', UPDATE: 'Reported and asked for more', RELEASE: 'Ended', EVENT: 'Sent as one message' }

export const RESULTS: Record<SessionGrantResult, string> = {
  SUCCESS: '',
  END_USER_SERVICE_DENIED: 'nothing, the session had ended or the line may not use this',
  QUOTA_MANAGEMENT_NOT_APPLICABLE: 'no limit',
  QUOTA_LIMIT_REACHED: 'nothing, no allowance and no money is left',
  RATING_FAILED: 'nothing, the offer has no price for it',
}

export const ABORT_REASONS: Record<SessionAbortReason, string> = {
  LINE_ENDED: 'The line was ended.',
  LINE_BARRED: 'The line was suspended or barred.',
  ACCOUNT_CLOSED: 'The account was closed.',
  UNKNOWN_TO_NETWORK: 'The network no longer knew the session.',
}

export const NEVER_ENDED = 'No report came in time, so what was kept is free again.'

export const NOTICE_REASONS: Record<SessionNoticeReason, string> = {
  OFFERS_CHANGED: 'Ask again, the plan changed',
  MONEY_CAME: 'Ask again, money came in',
  CAP_LIFTED: 'Ask again, a spending cap was lifted',
  LINE_ENDED: 'Stop, the line was ended',
  LINE_BARRED: 'Stop, the line was suspended or barred',
  ACCOUNT_CLOSED: 'Stop, the account was closed',
}

export const UNFUNDED_REASONS: Record<UnfundedReason, string> = {
  FUNDS: 'The wallet was empty',
  CAP: 'Past a spending cap',
  NO_PRICE: 'The offer has no price',
  NO_LINE: 'No line was found',
}

export const NOTICE_STATES: Record<SessionNoticeState, string> = {
  WAITING: 'On its way',
  TOLD: 'Taken',
  UNKNOWN: 'The network does not know the session',
  REFUSED: 'Not sent, the address is not allowed',
  UNHEARD: 'Given up, the network did not take it',
  NEEDLESS: 'Not needed, the session had ended',
}

export const ANOMALIES: Record<SessionAnomaly, string> = {
  SEQUENCE_GAP: 'A report between two others never arrived. Its use may come later in a file.',
  SEQUENCE_BACK: 'An old report came again under a number that was never seen. It was refused.',
  CONTENT_CHANGED: 'A report was sent twice with different content. The first one counts.',
  UNKNOWN_SESSION: 'We never saw the start of this session. Its use is charged all the same.',
  FOREIGN_SESSION: 'Another network function tried to change this session. It was refused.',
  NO_CHARGING_ID: 'The session has no charging id, so it cannot be compared with a file.',
  TOTAL_DIFFERS: 'Upload and download do not add up to the total. The total counts.',
  TIME_IMPLAUSIBLE: 'A time was far in the past or in the future. The time of sending counts.',
  OTHER_SUBSCRIBER: 'A report named another subscriber. The line that started the session pays.',
  CHARGING_ID_REUSED: 'The charging id was used before within a week.',
  RETRY_NOT_PROVEN: 'It was marked as sent again, but nothing earlier fits. It was charged.',
}

const known = (group: number) => GROUPS[group as keyof typeof GROUPS] as (typeof GROUPS)[keyof typeof GROUPS] | undefined

export const groupName = (group: number) => known(group)?.label ?? `Rating group ${String(group)}`

export const measureOfGroup = (group: number): Measure => known(group)?.measure ?? 'BYTE'

export const SOURCES: Record<UsageSource, string> = {
  SESSION: 'Counted while it was used',
  EVENT: 'Sent as one message',
  RECORD: 'Came in a usage file',
  REVERSAL: 'Taken back',
}

export const RERATING_STATES: Record<ReratingState, StateMap[string]> = {
  PLANNED: { word: 'Is being compared', tone: 'quiet' },
  COMPARED: { word: 'Compared', tone: 'waiting' },
  APPROVED: { word: 'Starts soon', tone: 'quiet' },
  RUNNING: { word: 'Running', tone: 'quiet' },
  DONE: { word: 'Done', tone: 'good' },
  FAILED: { word: 'Failed', tone: 'danger' },
}

export const RERATING_FAILURES: Record<ReratingJobFailure, string> = {
  PRICE_MISSING: 'The new offer has no price for some of this usage. Plan it again with another version.',
  SESSION_OPEN: 'A session of the account is running. Plan it again when the session has ended.',
  RERATING_DAYS: 'Some of this usage is more than 90 days old, and the allowance that paid for it is closed. Plan it again with a later first day.',
}
