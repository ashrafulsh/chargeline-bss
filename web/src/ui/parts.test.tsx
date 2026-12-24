import { act, cleanup, fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { Amount, AppFrame, Changes, ChoiceList, ConfirmAction, FormField, FormPage, IdText, LinkButton, PageTabs, StateView, StatusTag, When } from './index'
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
  [
    'empty',
    <StateView kind="empty" title="No bills yet">
      <p>Start a bill run.</p>
    </StateView>,
    ['No bills yet', 'Start a bill run.'],
  ],
  [
    'error',
    <StateView kind="error" title="Not loaded" failure={{ message: 'The database is away.', traceId: 'abc123' }} onRetry={vi.fn()} />,
    ['Not loaded', 'The database is away.', 'Try again', 'abc123'],
  ],
  ['forbidden', <StateView kind="forbidden" permission="invoice.read" />, ['You may not open this page', 'invoice.read']],
  [
    'old',
    <StateView kind="old" since="2026-12-23T08:00:00Z" failure={{ message: 'The server is away.' }} onRetry={vi.fn()} />,
    ['Shown as of 23 Dec 2026, 09:00 CET', 'The server is away.'],
  ],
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
  show(
    <AppFrame
      tasks={[
        { to: '/bills', label: 'Bills' },
        { to: '/orders', label: 'Orders' },
      ]}
    >
      Text
    </AppFrame>,
    '/bills/INV-1',
  )
  expect(screen.getByRole('link', { name: 'Bills' }).getAttribute('aria-current')).toBe('page')
  expect(screen.getByRole('link', { name: 'Orders' }).getAttribute('aria-current')).toBeNull()
})

test('a page below another task marks only its own task', () => {
  show(
    <AppFrame
      tasks={[
        { to: '/console', label: 'Overview', end: true },
        { to: '/console/users', label: 'Staff' },
      ]}
    >
      Text
    </AppFrame>,
    '/console/users/new',
  )
  expect(screen.getByRole('link', { name: 'Staff' }).getAttribute('aria-current')).toBe('page')
  expect(screen.getByRole('link', { name: 'Overview' }).getAttribute('aria-current')).toBeNull()
})

test.each([
  ['2027-10-30T22:00:00Z', '31 Oct 2027, 00:00 CEST'],
  ['2027-10-31T00:30:00Z', '31 Oct 2027, 02:30 CEST'],
  ['2027-10-31T01:30:00Z', '31 Oct 2027, 02:30 CET'],
  ['2027-10-31T23:00:00Z', '1 Nov 2027, 00:00 CET'],
])('the day of 25 hours in Berlin: %s is %s', (at, shown) => {
  expect(textOf(<When at={at} />)).toBe(shown)
})

test('a link that looks like a button opens the page without loading the app again', async () => {
  const view = show(<LinkButton to="/?q=new">Add</LinkButton>)
  const link = screen.getByRole('link', { name: 'Add' })
  expect(link.getAttribute('href')).toBe('/?q=new')
  await userEvent.click(link)
  expect(view.address()).toBe('?q=new')
})

test('a list of choices has a name, explains each choice and gives back what is ticked', async () => {
  const save = vi.fn<(values: object) => Promise<void>>().mockResolvedValue()
  show(
    <FormPage submit="Save" saved="Saved." initial={{ roles: ['agent'] }} onSave={save}>
      <FormField name="roles" label="Roles">
        <ChoiceList
          label="Roles"
          choices={[
            { value: 'agent', label: 'Agent', text: 'Serves customers.' },
            { value: 'auditor', label: 'Auditor', text: 'Reads everything.' },
          ]}
        />
      </FormField>
    </FormPage>,
  )
  const roles = within(screen.getByRole('group', { name: 'Roles' }))
  expect(roles.getByRole<HTMLInputElement>('checkbox', { name: /^Agent/ }).checked).toBe(true)
  await userEvent.click(roles.getByRole('checkbox', { name: 'Auditor Reads everything.' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))
  await screen.findByText('Saved.')
  expect(save.mock.calls).toEqual([[{ roles: ['agent', 'auditor'] }]])
})

test('a change shows lists as words and tells an empty list from a missing value', () => {
  show(<Changes before={{ roles: ['agent', 'supervisor'], limit: { amount: '5.00' } }} after={{ roles: [], limit: undefined }} />)
  expect(screen.getByRole('row', { name: 'roles agent, supervisor none' })).toBeTruthy()
  expect(screen.getByRole('row', { name: 'limit {"amount":"5.00"} –' })).toBeTruthy()
})

test('the tabs of a page are links and the one in the address is marked', () => {
  const tabs = [
    { name: 'overview', label: 'Overview' },
    { name: 'accounts', label: 'Accounts' },
  ]
  const { unmount } = show(<PageTabs label="About" tabs={tabs} />, '/one?tab=accounts')
  expect(screen.getByRole('link', { name: 'Accounts' }).getAttribute('aria-current')).toBe('page')
  expect(screen.getByRole('link', { name: 'Overview' }).getAttribute('href')).toBe('/one')
  unmount()
  show(<PageTabs label="About" tabs={tabs} />, '/one?tab=nowhere')
  expect(screen.getByRole('link', { name: 'Overview' }).getAttribute('aria-current')).toBe('page')
})
