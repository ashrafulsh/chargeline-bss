export const ME = '/auth/me'

const SESSIONS_AWAY = 'urn:chargeline:problem:sessions.unavailable'

export function loginAddress(page: string | null) {
  return page ? `/auth/login?return=${encodeURIComponent(page)}` : '/auth/login'
}

export function wayToLogin(url: string, { status, type }: { status: number; type: string | undefined }) {
  const page = location.pathname + location.search
  if (status === 401) return url === ME ? loginAddress(page) : `/login?reason=expired&return=${encodeURIComponent(page)}`
  if (url === ME && type === SESSIONS_AWAY) return `/login?reason=sessions&return=${encodeURIComponent(page)}`
  return undefined
}
