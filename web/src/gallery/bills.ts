import type { Column, StateMap } from '../ui'

export interface Bill {
  id: string
  number: string
  customer: string
  total: string
  net: string
  tax: string
  open: string
  currency: string
  state: string
  sent: string
}

export const SENT_AT = '2026-12-01T08:05:00Z'

export const BILL_STATES: StateMap = {
  draft: { word: 'draft', tone: 'quiet' },
  sent: { word: 'sent', tone: 'waiting' },
  paid: { word: 'paid', tone: 'good' },
  overdue: { word: 'overdue', tone: 'warn' },
  failed: { word: 'not delivered', tone: 'danger' },
}

function bill(serial: number, customer: string, total: string, state: string, open = total): Bill {
  const number = `INV-2026-${String(serial).padStart(6, '0')}`
  return { id: number, number, customer, total, net: total, tax: '0.00', open, currency: 'EUR', state, sent: SENT_AT }
}

export const BILLS: Bill[] = [
  bill(101, 'Maria Lindqvist', '52.58', 'paid', '0.00'),
  bill(102, 'Nordwind Logistics GmbH', '99999999999999.99', 'sent'),
  bill(103, 'شركة الاتصالات المتقدمة', '1204.10', 'overdue'),
  bill(104, 'สมชาย ใจดี', '8.00', 'sent'),
  bill(105, `Donaudampfschifffahrts${'gesellschaft'.repeat(15)}`, '-18.40', 'paid'),
  bill(106, '<img src=x onerror=alert(1)>', '-0.00', 'draft'),
  bill(107, 'Zoë Đặng', '111.11', 'failed'),
  bill(108, 'Kwame Mensah', '888.88', 'SOMETHING_NEW'),
]

const NAMES = ['Maria Lindqvist', 'Kwame Mensah', 'Zoë Đặng', 'Ravi Menon', 'Ana Ferreira', 'Olu Adeyemi']
const TURNS = ['paid', 'sent', 'paid', 'overdue']

export const MANY_BILLS: Bill[] = Array.from({ length: 1000 }, (_, serial) =>
  bill(
    serial + 1,
    NAMES[serial % NAMES.length] ?? '',
    `${String((serial * 737) % 9000)}.${String(serial % 100).padStart(2, '0')}`,
    TURNS[serial % TURNS.length] ?? '',
  ),
)

function money(name: 'total' | 'net' | 'tax' | 'open', title: string): Column<Bill> {
  return { name, title, type: 'amount', value: (row) => ({ amount: row[name], currency: row.currency }) }
}

const NUMBER: Column<Bill> = { name: 'number', title: 'Bill', type: 'id', value: (row) => row.number }
const CUSTOMER: Column<Bill> = { name: 'customer', title: 'Customer', type: 'text', value: (row) => row.customer, sortable: true }
const STATE: Column<Bill> = { name: 'state', title: 'State', type: 'state', value: (row) => row.state, states: BILL_STATES }
const SENT: Column<Bill> = { name: 'sent', title: 'Sent', type: 'time', value: (row) => row.sent, optional: true }

export const BILL_COLUMNS: Column<Bill>[] = [CUSTOMER, NUMBER, STATE, SENT, money('total', 'Total')]

export const WIDE_COLUMNS: Column<Bill>[] = [
  NUMBER,
  CUSTOMER,
  STATE,
  SENT,
  money('net', 'Net'),
  money('tax', 'Tax'),
  money('total', 'Total'),
  money('open', 'Open'),
]
