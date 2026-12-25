import type { FalloutCode, FalloutEntry, FalloutState, Repair } from '../generated/commerce'
import { TASKS } from '../orders/words'
import type { StateMap } from '../ui'

export const CASE_STATES: Record<FalloutState, StateMap[string]> = {
  OPEN: { word: 'Nobody works on it', tone: 'warn' },
  ASSIGNED: { word: 'Somebody works on it', tone: 'waiting' },
  RESOLVED: { word: 'Solved', tone: 'good' },
}

export const DUE: StateMap = {
  LATE: { word: 'Too late', tone: 'danger' },
  SOON: { word: 'Within the hour', tone: 'warn' },
  IN_TIME: { word: 'In time', tone: 'quiet' },
}

export const CODES: Record<FalloutCode, { word: string; text: string }> = {
  'NET-409-NUMBER': { word: 'Number refused', text: 'The network does not take this phone number. It needs another one.' },
  'NET-409-SIM': { word: 'SIM card refused', text: 'The network does not know this SIM card, or another line uses it. It needs another one.' },
  'NET-422-PROFILE': {
    word: 'Speed unknown',
    text: 'The network does not know the speed of this offer. Have it added there first, then try again.',
  },
  'TECH-EXHAUSTED': { word: 'No answer', text: 'The step failed six times without an answer. When many orders show this, the network is down.' },
  'LINE-BUSY': { word: 'Line is busy', text: 'The day of this order has come, but another order still works on the line.' },
  'STATE-MISMATCH': { word: 'Network disagrees', text: 'The network says that the line is in another state than Chargeline believes.' },
}

export const REPAIRS: Record<Repair, string> = {
  RETRY: 'Try again',
  CHANGE_NUMBER: 'Change number',
  CHANGE_SIM: 'Change SIM card',
  MARK_DONE: 'Mark as done',
  ROLL_BACK: 'Roll back',
}

const ANSWERS: Record<string, string> = { DONE: 'Done', SILENT: 'No answer', 'NET-409-OLDER': 'A newer command was faster' }

export const answerOf = (answer: string) => ANSWERS[answer] ?? (CODES as Record<string, { word: string } | undefined>)[answer]?.word ?? answer

const ONE_HOUR = 3_600_000

export function dueOf({ dueAt }: FalloutEntry, now = Date.now()) {
  const left = Date.parse(dueAt) - now
  if (left < 0) return 'LATE'
  return left < ONE_HOUR ? 'SOON' : 'IN_TIME'
}

export function stepOf({ task, compensation }: FalloutEntry) {
  const step = (TASKS as Record<string, string | undefined>)[task] ?? task
  return compensation ? `Undo: ${step.toLowerCase()}` : step
}
