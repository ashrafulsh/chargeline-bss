import type { CustomerMatch, LineLeft, OrderPrice, PhoneNumber, Problem } from '../generated/commerce'
import { wayToLogin } from '../session/address'
import type { Failure, FieldFault } from '../ui'

interface ProblemWithDetails extends Problem {
  errors?: FieldFault[]
  matches?: CustomerMatch[]
  lines?: LineLeft[]
  numbers?: PhoneNumber[]
  shown?: OrderPrice
  orderId?: string
}

const TIME_LIMIT = 10_000
const UPLOAD_TIME_LIMIT = 300_000
const PROOF = '__Host-cl-csrf='

export class RequestFailed extends Error implements Failure {
  readonly status: number | undefined
  readonly traceId: string | undefined
  readonly faults: FieldFault[] | undefined
  readonly matches: CustomerMatch[] | undefined
  readonly lines: LineLeft[] | undefined
  readonly numbers: PhoneNumber[] | undefined
  readonly shown: OrderPrice | undefined
  readonly orderId: string | undefined

  constructor(message: string, problem?: ProblemWithDetails) {
    super(message)
    this.status = problem?.status
    this.traceId = problem?.traceId
    this.faults = problem?.errors
    this.matches = problem?.matches
    this.lines = problem?.lines
    this.numbers = problem?.numbers
    this.shown = problem?.shown
    this.orderId = problem?.orderId
  }
}

function newTrace() {
  const hex = Array.from(crypto.getRandomValues(new Uint8Array(24)), (byte) => byte.toString(16).padStart(2, '0')).join('')
  return `00-${hex.slice(0, 32)}-${hex.slice(32)}-01`
}

function headersOf({ method = 'GET', headers }: RequestInit) {
  const sent = new Headers(headers)
  const proof = document.cookie.split('; ').find((cookie) => cookie.startsWith(PROOF))
  sent.set('traceparent', newTrace())
  if (proof && method !== 'GET') sent.set('X-XSRF-TOKEN', proof.slice(PROOF.length))
  return sent
}

async function contentOf(response: Response): Promise<unknown> {
  if (response.headers.get('content-type')?.includes('json')) return response.json()
  return response.headers.has('content-disposition') ? response.blob() : undefined
}

export async function request<T>(url: string, options: RequestInit): Promise<T> {
  const timeLimit = AbortSignal.timeout(options.body instanceof FormData ? UPLOAD_TIME_LIMIT : TIME_LIMIT)
  const signal = options.signal ? AbortSignal.any([options.signal, timeLimit]) : timeLimit
  const response = await fetch(url, { ...options, headers: headersOf(options), signal }).catch((failure: unknown) => {
    if (options.signal?.aborted) throw failure
    throw new RequestFailed('The server cannot be reached. Try again in a moment.')
  })
  const content = await contentOf(response).catch((failure: unknown) => {
    if (options.signal?.aborted) throw failure
    throw new RequestFailed('The answer broke off. Try again in a moment.')
  })
  if (!response.ok) {
    const problem = content as ProblemWithDetails | undefined
    const login = wayToLogin(url, { status: response.status, type: problem?.type })
    if (login) {
      location.replace(login)
      return new Promise<never>(() => undefined)
    }
    throw new RequestFailed(problem?.detail ?? `The server answered ${String(response.status)}.`, { ...problem, status: response.status })
  }
  return content as T
}

export function ifStill(version: string) {
  return { headers: { 'If-Match': `"${version}"` } }
}

export function onlyOnce(key: string = crypto.randomUUID()) {
  return { headers: { 'Idempotency-Key': key } }
}

export function oncePerContent() {
  let known = { text: '', options: onlyOnce() }
  return (content: object) => {
    const text = JSON.stringify(content)
    if (text !== known.text) known = { text, options: onlyOnce() }
    return known.options
  }
}
