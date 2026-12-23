import { act, cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from './App'

function Broken(): never {
  throw new Error('bug')
}

beforeEach(() => {
  vi.stubGlobal('fetch', () => Promise.resolve(new Response('[]', { headers: { 'content-type': 'application/json' } })))
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

test.each([
  ['/', 'Service notices'],
  ['/console', 'Service notices'],
  ['/care', 'Self-care'],
  ['/console/nowhere', 'Page not found'],
])('%s opens "%s"', async (path, heading) => {
  render(<App router={createMemoryRouter(routes, { initialEntries: [path] })} />)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
})

test.each([
  ['stops', { Component: Broken }],
  ['does not load', { lazy: () => Promise.reject(new TypeError('Failed to fetch dynamically imported module')) }],
])('a page that %s keeps the menu, and the next page works', async (_name, broken) => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  const pages = routes.at(-1)?.children?.[0]?.children ?? []
  pages.unshift({ path: '/broken', ...broken })
  const router = createMemoryRouter(routes, { initialEntries: ['/care'] })
  render(<App router={router} />)
  await act(() => router.navigate('/broken'))
  pages.shift()
  expect(await screen.findByText('This page could not be shown')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Self-care' }))
  expect(await screen.findByRole('heading', { level: 1, name: 'Self-care' })).toBeTruthy()
})
