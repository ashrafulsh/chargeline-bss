import { useSearchParams } from 'react-router'
import { Button, PageHeader, PublicFrame } from '../ui'
import { loginAddress } from './address'

interface Reason {
  title: string
  text: string
}

const FIRST: Reason = { title: 'Sign in to Chargeline', text: 'Use the account your company gave you.' }

const REASONS = new Map<string | null, Reason>([
  [
    'expired',
    {
      title: 'Your session has ended',
      text: 'A session ends after 30 minutes without use, and after 8 hours in any case. Sign in to go back to the page you had open.',
    },
  ],
  ['signed-out', { title: 'You are signed out', text: 'Other people who use this computer cannot open your account.' }],
  ['failed', { title: 'The sign-in did not finish', text: 'The sign-in page may have been open for too long, or was used twice. Start again.' }],
  [
    'unavailable',
    {
      title: 'Nobody can sign in right now',
      text: 'The sign-in service does not answer. People who are signed in can go on working. Try again in a minute.',
    },
  ],
  [
    'sessions',
    {
      title: 'Everybody has been signed out',
      text: 'Chargeline cannot read who is signed in. Work that was saved is not lost. Try again in a minute.',
    },
  ],
  [
    'limited',
    {
      title: 'Too many people are signing in',
      text: 'Your network started more sign-ins within a minute than Chargeline allows. Wait a minute, then sign in.',
    },
  ],
])

export function LoginPage() {
  const [params] = useSearchParams()
  const { title, text } = REASONS.get(params.get('reason')) ?? FIRST
  return (
    <PublicFrame>
      <PageHeader title={title}>
        <p>{text}</p>
      </PageHeader>
      <Button type="primary" href={loginAddress(params.get('return'))}>
        Sign in
      </Button>
    </PublicFrame>
  )
}
