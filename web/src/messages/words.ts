import type { NotificationChannel, NotificationReason, NotificationState } from '../generated/commerce'
import type { StateMap } from '../ui'

const MESSAGES: Record<string, string> = {
  'allowance-80': '80% of an allowance is used',
  'allowance-100': 'An allowance is used up',
  'cap-80': 'A spending cap is near',
  'cap-100': 'A spending cap is reached',
  'cap-extra': 'Far past a lifted cap',
  'balance-exhausted': 'The credit limit is reached',
  'renewal-failed': 'A plan was not renewed',
  'line-active': 'A line is active',
}

export const nameOf = (type: string) => MESSAGES[type] ?? type

export const CHANNELS: Record<NotificationChannel, string> = { EMAIL: 'Email', SMS: 'SMS' }

export const LONGEST_TEXT: Record<NotificationChannel, number> = { EMAIL: 10_000, SMS: 480 }

export const STATES: Record<NotificationState, StateMap[string]> = {
  PLANNED: { word: 'Waits', tone: 'waiting' },
  QUEUED: { word: 'On its way', tone: 'waiting' },
  SENT: { word: 'Sent', tone: 'good' },
  FAILED: { word: 'Not delivered', tone: 'danger' },
  SUPPRESSED: { word: 'Held back', tone: 'quiet' },
}

export const REASONS: Record<NotificationReason, string> = {
  NO_ADDRESS: 'The customer has no address for it.',
  ADDRESS_UNREADABLE: 'The address could not be read.',
  VALUE_MISSING: 'The text needs a value that was missing.',
  REFUSED: 'The provider refused it.',
  PROVIDER_AWAY: 'The provider did not answer six times.',
  DAILY_LIMIT: 'The customer had ten messages that day.',
  TOO_OLD: 'The reason for it was more than a day old.',
}
