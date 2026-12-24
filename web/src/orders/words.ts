import type { Order, OrderItem, OrderItemWish, OrderState, OrderTask, OrderTaskKind, OrderTaskState } from '../generated/commerce'
import { REASONS } from '../lines/words'
import type { StateMap } from '../ui'

export const ORDER_STATES: Record<OrderState, StateMap[string]> = {
  DRAFT: { word: 'Draft', tone: 'quiet' },
  ACKNOWLEDGED: { word: 'Accepted', tone: 'waiting' },
  HELD: { word: 'Waits for credit', tone: 'warn' },
  REJECTED: { word: 'Rejected', tone: 'danger' },
  IN_PROGRESS: { word: 'Being carried out', tone: 'waiting' },
  COMPLETED: { word: 'Done', tone: 'good' },
  PARTIAL: { word: 'Partly done', tone: 'warn' },
  FAILED: { word: 'Failed', tone: 'danger' },
  CANCELLED: { word: 'Cancelled', tone: 'quiet' },
  ASSESSING_CANCELLATION: { word: 'Cancel asked for', tone: 'waiting' },
  PENDING_CANCELLATION: { word: 'Being cancelled', tone: 'waiting' },
}

export const TASKS: Record<OrderTaskKind, string> = {
  RESERVE_RESOURCES: 'Keep number and SIM',
  CREATE_SUBSCRIPTION: 'Create the line',
  NETWORK_ACTIVATE: 'Switch on',
  CONFIRM_ACTIVE: 'Confirm it works',
  NETWORK_MODIFY: 'Change the speed',
  APPLY_CHANGE: 'Change the offer',
  APPLY_STATE: 'Change the state',
  NETWORK_SET_STATE: 'Tell the network',
  NETWORK_DEACTIVATE: 'Switch off',
  CONFIRM_TERMINATED: 'Confirm the end',
  RELEASE_RESOURCES: 'Free number and SIM',
  NOTIFY: 'Tell the customer',
}

export const TASK_STATES: Record<OrderTaskState, StateMap[string]> = {
  PENDING: { word: 'Waits', tone: 'quiet' },
  READY: { word: 'Next', tone: 'waiting' },
  RUNNING: { word: 'Running', tone: 'waiting' },
  DONE: { word: 'Done', tone: 'good' },
  FAILED: { word: 'Failed', tone: 'danger' },
  SKIPPED: { word: 'Not needed', tone: 'quiet' },
  COMPENSATED: { word: 'Undone', tone: 'quiet' },
}

export function titleOf({ action, offer, addReason, removeReason }: OrderItem) {
  if (offer) return offer.name
  if (action === 'DELETE') return 'End of the line'
  if (action === 'NO_CHANGE') return 'No change'
  if (addReason) return `Suspend: ${REASONS[addReason].label.toLowerCase()}`
  return removeReason ? `Lift: ${REASONS[removeReason].label.toLowerCase()}` : 'Send the state again'
}

export function aboutOf({ action, line, number, iccid, accessRef, subscriptionId }: OrderItem) {
  if (accessRef) return `Access ${accessRef}`
  if (number ?? iccid) return [number, iccid ? `SIM ${iccid}` : undefined].filter(Boolean).join(', ')
  if (!subscriptionId) return 'Number and SIM are missing'
  return `${action === 'ADD' ? 'Extra for' : 'On'} ${line ?? 'a line without a number'}`
}

export function wishOf({ action, offer, subscriptionId, numberId, simId, accessRef, when, on }: OrderItem): OrderItemWish {
  return {
    action: action as OrderItemWish['action'],
    ...(offer ? { offeringVersionId: offer.offeringVersionId } : {}),
    ...(subscriptionId ? { subscriptionId } : {}),
    ...(numberId ? { numberId } : {}),
    ...(simId ? { simId } : {}),
    ...(accessRef ? { accessRef } : {}),
    ...(when === 'NEXT_CYCLE' ? { when } : {}),
    ...(on ? { on } : {}),
  }
}

export function columnsOf(tasks: OrderTask[]) {
  const byId = new Map(tasks.map((task) => [task.id, task]))
  const known = new Map<string, number>()
  const columnOf = ({ id, dependsOn }: OrderTask): number => {
    const found = known.get(id)
    if (found !== undefined) return found
    const column = Math.max(-1, ...dependsOn.flatMap((before) => byId.get(before) ?? []).map(columnOf)) + 1
    known.set(id, column)
    return column
  }
  tasks.forEach(columnOf)
  return known
}

export const nameOf = ({ number }: Pick<Order, 'number'>) => number ?? 'Draft order'

export const FREE_STOCK = 'free'
