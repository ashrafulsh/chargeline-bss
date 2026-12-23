import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { App, routes } from './App'

beforeEach(() => {
  vi.stubGlobal('fetch', () => Promise.resolve(new Response('[]', { headers: { 'content-type': 'application/json' } })))
})

afterEach(cleanup)

test.each([
  ['/', 'Service notices'],
  ['/console', 'Service notices'],
  ['/care', 'Self-care'],
  ['/console/nowhere', 'Page not found'],
])('%s opens "%s"', async (path, heading) => {
  render(<App router={createMemoryRouter(routes, { initialEntries: [path] })} />)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
})
