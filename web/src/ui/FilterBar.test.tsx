import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { createMemoryRouter, Link, RouterProvider } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { FilterBar, type Filter } from './FilterBar'
import { useAddress } from './address'
import { show } from './testing'

const FILTERS: Filter[] = [
  { type: 'search', name: 'q', label: 'Customer' },
  { type: 'choice', name: 'state', label: 'State', options: [{ value: 'open', label: 'open' }] },
]

const waiting = new Map<string, (rows: string) => void>()
const asked: string[] = []

function Page() {
  const search = useAddress().params.get('q') ?? ''
  const { data } = useQuery({
    queryKey: ['bills', search],
    queryFn: ({ signal }) => {
      asked.push(search)
      return new Promise<string>((resolve, reject) => {
        waiting.set(search, resolve)
        signal.addEventListener('abort', () => {
          reject(new DOMException('stopped', 'AbortError'))
        })
      })
    },
  })
  return (
    <>
      <FilterBar filters={FILTERS} />
      <output>{data}</output>
    </>
  )
}

function page() {
  return (
    <QueryClientProvider client={new QueryClient()}>
      <Page />
    </QueryClientProvider>
  )
}

function type(text: string) {
  fireEvent.change(screen.getByLabelText('Customer'), { target: { value: text } })
}

function pass(millis: number) {
  return act(() => vi.advanceTimersByTimeAsync(millis))
}

async function answer(search: string, rows: string) {
  waiting.get(search)?.(rows)
  await pass(0)
}

beforeEach(() => {
  vi.useFakeTimers()
  asked.length = 0
  waiting.clear()
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

test('ten keys typed quickly ask the server once', async () => {
  const { address } = show(page(), '/?after=x')
  for (let length = 1; length <= 10; length++) {
    type('lindqvists'.slice(0, length))
    act(() => {
      vi.advanceTimersByTime(50)
    })
  }
  expect(asked).toEqual([''])
  await pass(300)
  expect(asked).toEqual(['', 'lindqvists'])
  expect(address()).toBe('?q=lindqvists')
})

test('a slow older answer never replaces a newer one', async () => {
  show(page())
  type('li')
  await pass(300)
  type('lind')
  await pass(300)
  await answer('lind', 'rows of lind')
  await answer('li', 'rows of li')
  expect(screen.getByRole('status').textContent).toBe('rows of lind')
})

test('clearing the filters also drops a search that was not sent yet', async () => {
  const { address } = show(page(), '/?state=open')
  type('lind')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(1000)
  expect(address()).toBe('')
  expect(screen.getByLabelText<HTMLInputElement>('Customer').value).toBe('')
})

test('the field follows the address when somebody goes back or clears it', async () => {
  const { address } = show(page(), '/?q=maria&state=open')
  expect(screen.getByLabelText<HTMLInputElement>('Customer').value).toBe('maria')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(0)
  expect(address()).toBe('')
  expect(screen.getByLabelText<HTMLInputElement>('Customer').value).toBe('')
})

test('a choice that always has a value cannot be emptied and is not a filter to clear', async () => {
  const kinds: Filter[] = [
    {
      type: 'choice',
      name: 'kind',
      label: 'Kind',
      initial: 'events',
      options: [
        { value: 'events', label: 'Events' },
        { value: 'jobs', label: 'Jobs' },
      ],
    },
  ]
  show(<FilterBar filters={kinds} />)
  expect(screen.getByText('Events')).toBeTruthy()
  cleanup()
  const { address } = show(<FilterBar filters={[...kinds, ...FILTERS]} />, '/?kind=jobs&state=open')
  expect(screen.getByText('Jobs')).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(0)
  expect(address()).toBe('?kind=jobs')
  expect(screen.queryByRole('button', { name: 'Clear filters' })).toBeNull()
})

test('a field for a whole name waits until the person leaves it', async () => {
  const { address } = show(<FilterBar filters={[{ type: 'search', name: 'person', label: 'Customer', whole: 'Full username' }]} />)
  expect(screen.getByPlaceholderText('Full username')).toBeTruthy()
  type('maria')
  await pass(1000)
  expect(address()).toBe('')
  fireEvent.blur(screen.getByLabelText('Customer'))
  await pass(0)
  expect(address()).toBe('?person=maria')
})

test('a day is chosen, kept in the address and cleared', async () => {
  const { address } = show(<FilterBar filters={[{ type: 'date', name: 'from', label: 'From' }]} />)
  const field = screen.getByLabelText<HTMLInputElement>('From')
  expect(field.type).toBe('date')
  fireEvent.change(field, { target: { value: '2026-12-24' } })
  await pass(300)
  expect(address()).toBe('?from=2026-12-24')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(0)
  expect(address()).toBe('')
})

function Private() {
  const { hidden, change } = useAddress()
  return (
    <>
      <FilterBar filters={[{ type: 'search', name: 'who', label: 'Customer', hidden: true }]} />
      <output>{hidden.who ?? 'everybody'}</output>
      <button
        onClick={() => {
          change({ after: 'mark-2' }, { keepPlace: true })
        }}
      >
        Next page
      </button>
    </>
  )
}

test('a private search stays out of the address, lives through paging and can be cleared', async () => {
  const { address } = show(<Private />)
  type('mira')
  await pass(300)
  expect(screen.getByRole('status').textContent).toBe('mira')
  expect(address()).toBe('')
  fireEvent.click(screen.getByRole('button', { name: 'Next page' }))
  await pass(0)
  expect(address()).toBe('?after=mark-2')
  expect(screen.getByRole('status').textContent).toBe('mira')
  type('mira t')
  await pass(300)
  expect(address()).toBe('')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(0)
  expect(screen.getByRole('status').textContent).toBe('everybody')
})

test('a link that is followed right after typing is not taken back', async () => {
  let arrive: (page: { Component: () => string }) => void = () => undefined
  const router = createMemoryRouter([
    {
      path: '/',
      element: (
        <>
          <FilterBar filters={FILTERS} />
          <Link to="/other">Mira</Link>
        </>
      ),
    },
    {
      path: '/other',
      lazy: () =>
        new Promise<{ Component: () => string }>((resolve) => {
          arrive = resolve
        }),
    },
  ])
  render(<RouterProvider router={router} />)
  type('mira')
  fireEvent.click(screen.getByRole('link', { name: 'Mira' }))
  await pass(400)
  arrive({ Component: () => 'The other page' })
  await pass(0)
  expect(router.state.location.pathname).toBe('/other')
})
