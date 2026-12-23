import { act, cleanup, fireEvent, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { Amount, AppFrame, ConfirmAction, IdText, StateView, StatusTag, When } from './index'
import { show } from './testing'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

function textOf(part: ReactNode) {
  return show(part).container.textContent.replace(/\s/g, ' ')
}

const LONG_ID = '019430c2-7a00-7000-8000-00000000beef'

test.each<[string, ReactNode, string[]]>([
  ['empty', <StateView kind="empty" title="No bills yet"><p>Start a bill run.</p></StateView>, ['No bills yet', 'Start a bill run.']],
  ['error', <StateView kind="error" title="Not loaded" failure={{ message: 'The database is away.', traceId: 'abc123' }} onRetry={vi.fn()} />, ['Not loaded', 'The database is away.', 'Try again', 'abc123']],
  ['forbidden', <StateView kind="forbidden" permission="invoice.read" />, ['You may not open this page', 'invoice.read']],
  ['old', <StateView kind="old" since="2026-12-23T08:00:00Z" failure={{ message: 'The server is away.' }} onRetry={vi.fn()} />, ['Shown as of 23 Dec 2026, 09:00 CET', 'The server is away.']],
])('the state "%s" says its words', (_name, part, words) => {
  const text = textOf(part)
  for (const word of words) expect(text).toContain(word)
})

test('the state "loading" has a name for screen readers', () => {
  show(<StateView kind="loading" label="Loading bills" shape="rows" />)
  expect(screen.getByRole('status', { name: 'Loading bills' })).toBeTruthy()
})

test.each([
  ['1204.1', 'EUR', 'EUR 1,204.10'],
  ['-52.58', 'EUR', '-EUR 52.58'],
  ['-0.00', 'EUR', 'EUR 0.00'],
  ['99999999999999.99', 'EUR', 'EUR 99,999,999,999,999.99'],
  ['100', 'JPY', 'JPY 100'],
  ['abc', 'EUR', 'EUR abc'],
  ['1.00', 'coins', 'coins 1.00'],
])('the amount %s %s is shown as %s', (amount, currency, shown) => {
  expect(textOf(<Amount amount={amount} currency={currency} />)).toBe(shown)
})

test('a time is shown in the zone of the tenant and exactly on focus', async () => {
  show(<When at="2027-02-28T23:00:00Z" />)
  const time = screen.getByText('1 Mar 2027, 00:00 CET')
  fireEvent.focus(time)
  const exact = await screen.findByRole('tooltip')
  expect(exact.textContent).toContain('Monday')
  expect(exact.textContent).toContain('00:00:00.000 GMT+01:00, Europe/Berlin')
})

test('a time that cannot be read is shown as it came', () => {
  expect(textOf(<When at="yesterday" />)).toBe('yesterday')
})

test('an id is short on the page and whole in the copy', async () => {
  const user = userEvent.setup()
  show(<IdText id={LONG_ID} />)
  const short = screen.getByText('019430c2…beef')
  await user.click(screen.getByRole('button', { name: `Copy ${LONG_ID}` }))
  expect(await navigator.clipboard.readText()).toBe(LONG_ID)
  expect(await screen.findByText('Copied')).toBeTruthy()

  const setData = vi.fn()
  fireEvent.copy(short, { clipboardData: { setData } })
  expect(setData).toHaveBeenCalledWith('text/plain', LONG_ID)
})

test('a number that people read stays whole', () => {
  expect(textOf(<IdText id="INV-2026-000112" />)).toContain('INV-2026-000112')
})

test('without the right to copy the whole id is shown', async () => {
  const user = userEvent.setup()
  vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new DOMException('no', 'NotAllowedError'))
  show(<IdText id={LONG_ID} />)
  await user.click(screen.getByRole('button', { name: `Copy ${LONG_ID}` }))
  expect(await screen.findByText(LONG_ID)).toBeTruthy()
  await act(() => new Promise((done) => setTimeout(done, 2100)))
  expect(screen.getByText(LONG_ID)).toBeTruthy()
})

test('a state that the map does not know is shown as text', () => {
  expect(textOf(<StatusTag state="FROZEN" states={{}} />)).toBe('FROZEN')
})

test('Escape in a confirmation changes nothing', async () => {
  const run = vi.fn(() => Promise.resolve())
  show(<ConfirmAction action="Void invoice" object="INV-1" effect="This cannot be undone." onConfirm={run} />)
  await userEvent.click(screen.getByRole('button', { name: 'Void invoice' }))
  expect(await screen.findByText('Void invoice: INV-1')).toBeTruthy()
  await userEvent.keyboard('{Escape}')
  expect(run).not.toHaveBeenCalled()
})

test('a confirmation asks for the reason, shows a refusal and runs once per click', async () => {
  const run = vi.fn<(reason: string) => Promise<void>>().mockRejectedValueOnce(new Error('The invoice is paid.')).mockResolvedValue()
  show(<ConfirmAction action="Void invoice" object="INV-1" effect="This cannot be undone." askReason onConfirm={run} />)
  await userEvent.click(screen.getByRole('button', { name: 'Void invoice' }))
  const confirm = () => screen.getAllByRole<HTMLButtonElement>('button', { name: /Void invoice$/ }).at(-1) as HTMLButtonElement
  expect(confirm().disabled).toBe(true)
  await userEvent.type(screen.getByLabelText('Reason, kept with the change'), ' wrong customer ')
  await userEvent.click(confirm())
  expect((await screen.findByRole('alert')).textContent).toBe('The invoice is paid.')
  await userEvent.click(confirm())
  expect(run.mock.calls).toEqual([['wrong customer'], ['wrong customer']])
})

test('the menu marks the task in the address', () => {
  show(<AppFrame tasks={[{ to: '/bills', label: 'Bills' }, { to: '/orders', label: 'Orders' }]}>Text</AppFrame>, '/bills/INV-1')
  expect(screen.getByRole('link', { name: 'Bills' }).getAttribute('aria-current')).toBe('page')
  expect(screen.getByRole('link', { name: 'Orders' }).getAttribute('aria-current')).toBeNull()
})
