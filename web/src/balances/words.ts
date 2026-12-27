import type { BalanceChangeReason, BalanceChangeState, BalanceEntryKind, Bucket, BucketKind, BucketUnit, Cap } from '../generated/charging'
import type { StateMap } from '../ui'

export const KINDS: Record<BucketKind, string> = { ALLOWANCE: 'Allowance', WALLET: 'Wallet', CREDIT: 'Credit for usage', CAP: 'Spending cap' }

const WHAT: Record<BucketUnit, string> = { BYTE: 'Data', SECOND: 'Minutes', MESSAGE: 'Messages', MONEY: 'Money' }

export const ENTRIES: Record<BalanceEntryKind, string> = {
  GRANT: 'Given with the period',
  LIMIT: 'Limit changed',
  TOPUP: 'Top-up',
  MANUAL: 'Changed by hand',
  REFUND: 'Paid back to the customer',
  RENEWAL: 'Price of the period',
  PURCHASE: 'Bought from the wallet',
  REVERSAL: 'Taken back',
  RESERVE: 'Kept for usage',
  RELEASE: 'Set free again',
  SETTLE: 'Used',
  EXPIRY: 'Set free, the session fell silent',
}

export const REASONS: Record<BalanceChangeReason, string> = {
  GOODWILL: 'Goodwill',
  SERVICE_FAILURE: 'The service did not work',
  WRONG_CHARGE: 'Something was charged wrongly',
  WRONG_CREDIT: 'Something was credited wrongly',
}

export const CHANGE_STATES: Record<BalanceChangeState, StateMap[string]> = {
  PENDING: { word: 'Waits for approval', tone: 'waiting' },
  APPROVED: { word: 'Approved', tone: 'good' },
  REJECTED: { word: 'Rejected', tone: 'quiet' },
}

export const CAP_WORDS = 'roaming-cap-1'

export const capName = ({ code }: Pick<Cap, 'code'>) => (code === 'ROAMING' ? 'Roaming cap' : `Cap ${code}`)

export const titleOf = ({ kind, unit }: Pick<Bucket, 'kind' | 'unit'>) => (kind === 'ALLOWANCE' ? WHAT[unit] : KINDS[kind])

const MONEY_THEN_DATA = ['MONEY', 'BYTE', 'SECOND', 'MESSAGE']

export const inOrder = (buckets: Bucket[]) => buckets.toSorted((one, two) => MONEY_THEN_DATA.indexOf(one.unit) - MONEY_THEN_DATA.indexOf(two.unit))

export const isChangedByHand = ({ kind }: Pick<Bucket, 'kind'>) => kind === 'ALLOWANCE' || kind === 'WALLET'
