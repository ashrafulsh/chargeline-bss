import { act, cleanup, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { DataTable, type Column, type ListAnswer } from './DataTable'
import { show } from './testing'

interface Bill {
  id: string
  customer: string
  total: string
}

const COLUMNS: Column<Bill>[] = [
  { name: 'customer', title: 'Customer', type: 'text', value: (bill) => bill.customer, sortable: true },
  { name: 'total', title: 'Total', type: 'amount', value: (bill) => ({ amount: bill.total, currency: 'EUR' }) },
  { name: 'number', title: 'Number', type: 'id', value: (bill) => bill.id, optional: true },
]

const BILLS: Bill[] = [
  { id: 'INV-1', customer: 'Maria Lindqvist', total: '52.58' },
  { id: 'INV-2', customer: 'x'.repeat(200), total: '-1204.10' },
]

function table(answer: Partial<ListAnswer<Bill>> = {}, more: Partial<Parameters<typeof DataTable<Bill>>[0]> = {}) {
  return (
    <DataTable
      name="bills"
      label="Bills"
      answer={{ data: BILLS, error: null, isPending: false, dataUpdatedAt: Date.UTC(2026, 11, 23, 8), refetch: vi.fn(), ...answer }}
      columns={COLUMNS}
      rowId={(bill) => bill.id}
      empty={{ title: 'No bills yet' }}
      detail={{ title: (bill) => bill.id, body: (bill) => <p>Bill of {bill.customer}</p> }}
      {...more}
    />
  )
}

function row(name: string) {
  return screen.getByText(name).closest('tr') as HTMLTableRowElement
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

test('sorting is written into the address and read back from it', async () => {
  const { address } = show(table())
  await userEvent.click(screen.getByRole('columnheader', { name: 'Customer' }))
  expect(address()).toBe('?sort=customer')
  await userEvent.click(screen.getByRole('columnheader', { name: 'Customer' }))
  expect(address()).toBe('?sort=-customer')
  cleanup()

  show(table(), '/?sort=-customer')
  expect(screen.getByRole('columnheader', { name: 'Customer' }).getAttribute('aria-sort')).toBe('descending')
})

test('Enter opens the row, Escape closes it and the focus is back on the row', async () => {
  const { address } = show(table())
  row('Maria Lindqvist').focus()
  await userEvent.keyboard('{Enter}')
  expect(await screen.findByText('Bill of Maria Lindqvist')).toBeTruthy()
  expect(address()).toBe('?open=INV-1')

  await userEvent.keyboard('{Escape}')
  expect(address()).toBe('')
  await vi.waitFor(() => {
    expect(document.activeElement).toBe(row('Maria Lindqvist'))
  })
})

test('a link with an open row shows its drawer', async () => {
  show(table(), '/?open=INV-1')
  expect(await screen.findByText('Bill of Maria Lindqvist')).toBeTruthy()
})

test('a link to a row that is not on this page says so', async () => {
  show(table(), '/?open=INV-9')
  expect(await screen.findByText('This entry is not on this page')).toBeTruthy()
})

test('an open row stays open when a new answer no longer has it', async () => {
  function Page() {
    const [bills, setBills] = useState(BILLS)
    return (
      <>
        <button
          onClick={() => {
            setBills([])
          }}
        >
          New answer
        </button>
        {table({ data: bills })}
      </>
    )
  }
  show(<Page />, '/?open=INV-1')
  await screen.findByText('Bill of Maria Lindqvist')
  await userEvent.click(screen.getByText('New answer'))
  expect(screen.getByText('No bills yet')).toBeTruthy()
  expect(screen.getByText('Bill of Maria Lindqvist')).toBeTruthy()
})

test('a detail that throws leaves the table, and the next row opens', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  const detail = {
    title: (bill: Bill) => bill.id,
    body: (bill: Bill) => {
      if (bill.id === 'INV-1') throw new Error('bug')
      return <p>Bill of {bill.id}</p>
    },
  }
  show(table({}, { detail }), '/?open=INV-1')
  expect(await screen.findByText('This part of the page stopped working')).toBeTruthy()
  row('Maria Lindqvist').focus()
  await userEvent.keyboard('{Escape}')
  row('x'.repeat(200)).focus()
  await userEvent.keyboard('{Enter}')
  expect(await screen.findByText('Bill of INV-2')).toBeTruthy()
})

test('Back after closing a row does not open it again', async () => {
  const { address, back } = show(table(), '/?sort=customer')
  row('Maria Lindqvist').focus()
  await userEvent.keyboard('{Enter}')
  await screen.findByText('Bill of Maria Lindqvist')
  await userEvent.keyboard('{Escape}')
  await act(back)
  expect(address()).toBe('?sort=customer')
})

test('filters without a match do not claim that there is no data', () => {
  show(table({ data: [] }), '/?q=zzz')
  expect(screen.getByText('Nothing matches these filters')).toBeTruthy()
  expect(screen.queryByText('No bills yet')).toBeNull()
})

test('choosing another list is not a filter without a match', () => {
  show(table({ data: [] }, { otherLists: ['service'] }), '/?service=billing')
  expect(screen.getByText('No bills yet')).toBeTruthy()
})

test('a table without optional columns has no empty bar above it', () => {
  const { container } = show(table({}, { columns: COLUMNS.slice(0, 2) }))
  expect(container.querySelector('.cl-table-tools')).toBeNull()
})

test.each([2, 201])('head and %i rows are one table for a screen reader', (count) => {
  const many = Array.from({ length: count }, (_, number) => ({ id: `INV-${String(number)}`, customer: `Customer ${String(number)}`, total: '1.00' }))
  show(table({ data: many }))
  const whole = screen.getByRole('table', { name: 'Bills' })
  expect(whole.getAttribute('aria-rowcount')).toBe(String(count + 1))
  expect(within(whole).getAllByRole('columnheader')).toHaveLength(3)
  const first = within(whole).getByText('Customer 0').closest('[role=row]') as HTMLElement
  expect(first.getAttribute('aria-rowindex')).toBe('2')
  expect(within(first).getAllByRole('cell')).toHaveLength(3)
  expect(screen.getAllByRole('table')).toHaveLength(1)
})

test('copying a number does not open the row', async () => {
  const { address } = show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Copy INV-1' }))
  await userEvent.keyboard('{Enter}')
  expect(address()).toBe('')
})

test('a very long name stays on one line and is whole in the title', () => {
  show(table())
  const name = screen.getByText('x'.repeat(200))
  expect(name.className).toBe('cl-one-line')
  expect(name.title).toBe('x'.repeat(200))
})

test('amounts are right aligned and exact', () => {
  show(table())
  const cell = screen.getByText((text) => text.replace(/\s/g, ' ') === '-EUR 1,204.10').closest('td')
  expect(cell?.style.textAlign).toBe('right')
})

test('paging keeps the sort order, and a new sort order starts at the first page', async () => {
  const { address } = show(table({}, { next: 'INV-2' }), '/?sort=customer')
  await userEvent.click(screen.getByRole('button', { name: 'Next page' }))
  expect(address()).toBe('?sort=customer&after=INV-2')
  await userEvent.click(screen.getByRole('columnheader', { name: 'Customer' }))
  expect(address()).toBe('?sort=-customer')
})

test('an empty later page leads back to the first one', async () => {
  const { address } = show(table({ data: [] }), '/?after=INV-9')
  expect(screen.getByText('There is nothing on this page any more')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'First page' }))
  expect(address()).toBe('')
  expect(screen.getByText('No bills yet')).toBeTruthy()
})

test('an empty first page with more behind it still leads on', async () => {
  const { address } = show(table({ data: [] }, { next: 'INV-2' }))
  expect(screen.queryByText('No bills yet')).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Next page' }))
  expect(address()).toBe('?after=INV-2')
})

test('hidden columns are remembered for the user and the table', async () => {
  show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Columns' }))
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Number' }))
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
  expect(localStorage.getItem('cl.hidden.maria.bills')).toBe('["number"]')
  cleanup()

  show(table())
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
})

test.each(['not json', '{"number":true}', '[1]'])('a broken memory of columns is ignored: %s', (kept) => {
  localStorage.setItem('cl.hidden.maria.bills', kept)
  show(table())
  expect(screen.getByRole('columnheader', { name: 'Number' })).toBeTruthy()
})

test('a browser that keeps nothing still hides the column', async () => {
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
    throw new DOMException('full', 'QuotaExceededError')
  })
  show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Columns' }))
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Number' }))
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
})

test('old rows stay in view with their time when the server fails', async () => {
  const refetch = vi.fn()
  show(table({ error: new Error('The server cannot be reached.'), refetch }))
  const notice = screen.getByRole('alert')
  expect(notice.textContent).toContain('Shown as of 23 Dec 2026, 09:00 CET')
  expect(screen.getByText('Maria Lindqvist')).toBeTruthy()
  await userEvent.click(within(notice).getByRole('button', { name: 'Try again' }))
  expect(refetch).toHaveBeenCalledOnce()
})

test('a list of 201 rows draws only the rows in view', () => {
  const many = Array.from({ length: 201 }, (_, number) => ({ id: `INV-${String(number)}`, customer: `Customer ${String(number)}`, total: '1.00' }))
  show(table({ data: many }))
  expect(screen.getByText('Customer 0')).toBeTruthy()
  expect(screen.queryByText('Customer 200')).toBeNull()
})

test('a part that throws leaves the rest of the page alone', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  const broken: Column<Bill>[] = [
    {
      name: 'x',
      title: 'X',
      type: 'text',
      value: () => {
        throw new Error('bug')
      },
    },
  ]
  show(
    <>
      <p>Rest of the page</p>
      <DataTable
        name="broken"
        label="Bills"
        answer={{ data: BILLS, error: null, isPending: false, dataUpdatedAt: 0, refetch: vi.fn() }}
        columns={broken}
        rowId={(bill) => bill.id}
        empty={{ title: 'No bills yet' }}
      />
    </>,
  )
  await act(() => Promise.resolve())
  expect(screen.getByText('This part of the page stopped working')).toBeTruthy()
  expect(screen.getByText('Rest of the page')).toBeTruthy()
})
