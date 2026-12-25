export interface FieldFault {
  code?: string
  pointer: string
  detail: string
}

export interface Failure {
  message: string
  status?: number | undefined
  traceId?: string | undefined
  faults?: FieldFault[] | undefined
}

export function asFailure(thrown: unknown): Failure {
  return thrown instanceof Error ? thrown : { message: String(thrown) }
}
