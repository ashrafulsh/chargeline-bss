import { cleanup, renderHook, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, test, vi } from 'vitest'
import { FormField, FormPage } from './FormPage'
import { useFormats } from './formats'
import { FormRows, useFormValue } from './FormRows'
import { quantityText, QuantityInput, type Measure } from './QuantityInput'
import { Input } from 'antd'
import { show } from './testing'

afterEach(cleanup)

test.each([
  [5_368_709_120, 'BYTE', '5 GiB'],
  [102_400, 'BYTE', '100 KiB'],
  [1_610_612_736, 'BYTE', '1536 MiB'],
  [1025, 'BYTE', '1025 B'],
  [0, 'BYTE', '0 B'],
  [18_000, 'SECOND', '300 min'],
  [90, 'SECOND', '90 s'],
  [1, 'MESSAGE', '1 message'],
  [100, 'MESSAGE', '100 messages'],
] as const)('%d of %s is written as %s', (units, measure, text) => {
  expect(quantityText(units, measure)).toBe(text)
})

test('a long quantity is written with the separators of the reader', () => {
  const { result } = renderHook(useFormats)
  expect(result.current.quantity(1_000_000_001, 'BYTE')).toBe('1,000,000,001 B')
  expect(result.current.count(1_234_567)).toBe('1,234,567')
})

function Row({ index }: { index: number }) {
  const measure = useFormValue<Measure>(['rows', index, 'measure']) ?? 'BYTE'
  return (
    <>
      <FormField name={[index, 'measure']} label="Measure">
        <Input />
      </FormField>
      <FormField name={[index, 'amount']} label="Amount">
        <QuantityInput label="Amount" measure={measure} />
      </FormField>
    </>
  )
}

const FIRST = { measure: 'BYTE', amount: 5_368_709_120 }

function rows(onSave: (values: object) => Promise<unknown>) {
  show(
    <FormPage<object> submit="Save" saved="Saved." initial={{ rows: [FIRST] }} onSave={onSave}>
      <FormRows name="rows" label="Allowance" add="Add an allowance" blank={{ measure: 'SECOND' }}>
        {(index) => <Row index={index} />}
      </FormRows>
    </FormPage>,
  )
}

function row(number: number) {
  return within(screen.getByRole('group', { name: `Allowance ${String(number)}` }))
}

test('an amount is typed in the unit people use and saved in the smallest one', async () => {
  const save = vi.fn(() => Promise.resolve())
  rows(save)
  const amount = row(1).getByLabelText<HTMLInputElement>('Amount')
  expect(amount.value).toBe('5')
  await userEvent.clear(amount)
  await userEvent.type(amount, '1.5')
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await waitFor(() => {
    expect(save).toHaveBeenCalledWith({ rows: [{ measure: 'BYTE', amount: 1_610_612_736 }] })
  })
  expect(amount.value).toBe('1.5')
})

test('another unit counts the same number again', async () => {
  const save = vi.fn(() => Promise.resolve())
  rows(save)
  await userEvent.click(row(1).getByRole('combobox', { name: 'Unit of amount' }))
  await userEvent.click(await screen.findByTitle('MiB'))
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await waitFor(() => {
    expect(save).toHaveBeenCalledWith({ rows: [{ measure: 'BYTE', amount: 5_242_880 }] })
  })
})

test('rows are added with what is usual and removed by their number', async () => {
  const save = vi.fn(() => Promise.resolve())
  rows(save)
  await userEvent.click(screen.getByRole('button', { name: 'Add an allowance' }))
  await userEvent.type(row(2).getByLabelText('Amount'), '90')
  await userEvent.click(row(1).getByRole('button', { name: 'Remove allowance 1' }))
  expect(row(1).getByLabelText<HTMLInputElement>('Amount').value).toBe('90')
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await waitFor(() => {
    expect(save).toHaveBeenCalledWith({ rows: [{ measure: 'SECOND', amount: 90 }] })
  })
})

test('a number that a computer cannot halve exactly is still a whole number of seconds', async () => {
  const save = vi.fn(() => Promise.resolve())
  rows(save)
  await userEvent.click(screen.getByRole('button', { name: 'Add an allowance' }))
  await userEvent.click(row(2).getByRole('combobox', { name: 'Unit of amount' }))
  await userEvent.click(await screen.findByTitle('min'))
  await userEvent.type(row(2).getByLabelText('Amount'), '4.1')
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await waitFor(() => {
    expect(save).toHaveBeenCalledWith({ rows: [FIRST, { measure: 'SECOND', amount: 246 }] })
  })
})

test('the keyboard stays in the form when a row is removed', async () => {
  rows(() => Promise.resolve())
  await userEvent.click(row(1).getByRole('button', { name: 'Remove allowance 1' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Add an allowance' }))
})

test('a refused value in a row is shown at its field', async () => {
  rows(() => Promise.reject(Object.assign(new Error('One value is wrong.'), { status: 422, faults: [{ pointer: '/rows/0/amount', detail: 'Too much.' }] })))
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  expect(await row(1).findByText('Too much.')).toBeTruthy()
  expect(screen.getByRole('alert').textContent).not.toContain('Too much.')
})

test('the buttons beside the form know whether something is not saved yet', async () => {
  show(
    <FormPage<{ name: string }>
      submit="Save"
      saved="Saved."
      initial={{ name: 'Field' }}
      onSave={() => Promise.resolve()}
      beside={({ changed, goTo }) => (
        <button
          type="button"
          disabled={changed}
          onClick={() => {
            goTo('/name')
          }}
        >
          Go
        </button>
      )}
    >
      <FormField name="name" label="Name">
        <Input />
      </FormField>
    </FormPage>,
  )
  const go = screen.getByRole<HTMLButtonElement>('button', { name: 'Go' })
  const name = screen.getByLabelText('Name')
  await userEvent.click(go)
  expect(document.activeElement).toBe(name)
  await userEvent.type(name, ' 20')
  expect(go.disabled).toBe(true)
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await waitFor(() => {
    expect(go.disabled).toBe(false)
  })
})
