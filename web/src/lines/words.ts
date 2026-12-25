import type { NumberState, SimState, SubscriptionState, SubscriptionStepAction, SuspensionReason } from '../generated/commerce'
import type { StateMap } from '../ui'

export const STATES: Record<SubscriptionState, StateMap[string]> = {
  CREATED: { word: 'Created', tone: 'waiting' },
  PENDING_ACTIVE: { word: 'Being activated', tone: 'waiting' },
  ACTIVE: { word: 'Active', tone: 'good' },
  SUSPENDED: { word: 'Suspended', tone: 'warn' },
  PENDING_TERMINATE: { word: 'Ends soon', tone: 'waiting' },
  TERMINATED: { word: 'Ended', tone: 'quiet' },
  CANCELLED: { word: 'Cancelled', tone: 'quiet' },
}

export const NUMBER_STATES: Record<NumberState, StateMap[string]> = {
  AVAILABLE: { word: 'Free', tone: 'good' },
  RESERVED: { word: 'Held', tone: 'waiting' },
  ASSIGNED: { word: 'In use', tone: 'quiet' },
  QUARANTINE: { word: 'Resting', tone: 'waiting' },
  RETIRED: { word: 'Retired', tone: 'quiet' },
}

export const SIM_STATES: Record<SimState, StateMap[string]> = {
  AVAILABLE: { word: 'Free', tone: 'good' },
  RESERVED: { word: 'Held', tone: 'waiting' },
  ASSIGNED: { word: 'In use', tone: 'quiet' },
  RETIRED: { word: 'Retired', tone: 'quiet' },
}

export const REASONS: Record<SuspensionReason, { label: string; text: string }> = {
  CUSTOMER: { label: 'The customer asked for it', text: 'For example a lost phone.' },
  FRAUD: { label: 'Suspected fraud', text: 'Somebody else may be using the line.' },
  DUNNING: { label: 'Unpaid bill', text: 'Billing sets and lifts this one.' },
}

export const STEPS: Record<SubscriptionStepAction, string> = {
  CREATE: 'Created',
  ACCEPT: 'Order accepted',
  ACTIVATE: 'Activated',
  CANCEL: 'Cancelled',
  SUSPEND: 'Suspended',
  RESUME: 'Reason lifted',
  CHANGE_OFFER: 'Offer changed',
  TERMINATE: 'End decided',
  WITHDRAW: 'End taken back',
  END: 'Ended',
}

export const LEAST_DIGITS = 2
const MOST_DIGITS = 15

export const digitsOf = (typed: string | null) => (typed ?? '').replace(/\D/g, '').slice(-MOST_DIGITS)

export const wordsOf = (states: Record<string, StateMap[string]>) => Object.entries(states).map(([value, state]) => ({ value, label: state?.word ?? value }))
