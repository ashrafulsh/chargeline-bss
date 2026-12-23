import type { Problem } from '../generated/commerce'
import type { Failure, FieldFault } from '../ui'

interface ProblemWithDetails extends Problem {
  traceId?: string
  errors?: FieldFault[]
}

const TIME_LIMIT = 10_000

export class RequestFailed extends Error implements Failure {
  readonly status: number | undefined
  readonly traceId: string | undefined
  readonly faults: FieldFault[] | undefined

  constructor(message: string, problem?: ProblemWithDetails) {
    super(message)
    this.status = problem?.status
    this.traceId = problem?.traceId
    this.faults = problem?.errors
  }
}

export async function request<T>(url: string, options: RequestInit): Promise<T> {
  const timeLimit = AbortSignal.timeout(TIME_LIMIT)
  const signal = options.signal ? AbortSignal.any([options.signal, timeLimit]) : timeLimit
  const response = await fetch(url, { ...options, signal }).catch((failure: unknown) => {
    if (options.signal?.aborted) throw failure
    throw new RequestFailed('The server cannot be reached. Try again in a moment.')
  })
  const isJson = response.headers.get('content-type')?.includes('json') ?? false
  const content: unknown = isJson ? await response.json() : undefined
  if (!response.ok) {
    const problem = content as ProblemWithDetails | undefined
    throw new RequestFailed(problem?.detail ?? `The server answered ${String(response.status)}.`, { ...problem, status: response.status })
  }
  return content as T
}
