import { afterEach, expect, test, vi } from 'vitest'
import { request } from './request'

afterEach(() => {
  vi.unstubAllGlobals()
})

test('every call begins a trace of its own', async () => {
  const server = vi.fn<typeof fetch>(() => Promise.resolve(new Response()))
  vi.stubGlobal('fetch', server)

  await request('/api/one', { headers: { 'If-Match': '"1"' } })
  await request('/api/two', { method: 'POST' })

  const sent = server.mock.calls.map(([, options]) => new Headers(options?.headers))
  const traces = sent.map((headers) => headers.get('traceparent') ?? '')
  expect(traces.every((trace) => /^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/.test(trace))).toBe(true)
  expect(new Set(traces).size).toBe(2)
  expect(sent[0]?.get('If-Match')).toBe('"1"')
})
