import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Navigate, Outlet, RouterProvider, useLoaderData, useRouteError, type createBrowserRouter, type LoaderFunctionArgs, type RouteObject } from 'react-router'
import { request } from './api/request'
import { ME } from './session/address'
import { Account, AppFrame, PageHeader, StateView, UiProvider } from './ui'

const FRESH_FOR = 30_000

const TASKS = [
  { to: '/console', label: 'Service notices' },
  { to: '/care', label: 'Self-care' },
]

const gallery: RouteObject[] =
  import.meta.env.MODE === 'production' ? [] : [{ path: '/dev/ui/:part?', lazy: async () => ({ Component: (await import('./gallery/Gallery')).Gallery }) }]

interface Person {
  id: string
  name: string
}

function whoIsSignedIn({ request: { signal } }: LoaderFunctionArgs) {
  return request<Person>(ME, { signal })
}

async function signOut() {
  await request('/auth/logout', { method: 'POST' })
  location.replace('/login?reason=signed-out')
}

function Frame() {
  const { id, name } = useLoaderData<typeof whoIsSignedIn>()
  useEffect(() => {
    const comeBack = () => {
      request<Person>(ME, {}).then(
        (person) => {
          if (person.id !== id) location.reload()
        },
        () => undefined,
      )
    }
    addEventListener('focus', comeBack)
    return () => {
      removeEventListener('focus', comeBack)
    }
  }, [id])
  return (
    <AppFrame tasks={TASKS} account={<Account name={name} onSignOut={signOut} />}>
      <Outlet />
    </AppFrame>
  )
}

function PageFault() {
  const thrown = useRouteError()
  return (
    <StateView
      kind="error"
      title="This page could not be shown"
      failure={{ message: thrown instanceof Error ? thrown.message : 'The page stopped working.' }}
      onRetry={() => {
        location.reload()
      }}
    />
  )
}

function PlainPage({ title, text }: { title: string; text: string }) {
  return (
    <>
      <PageHeader title={title} />
      <p>{text}</p>
    </>
  )
}

export const routes: RouteObject[] = [
  ...gallery,
  { path: '/login', lazy: async () => ({ Component: (await import('./session/LoginPage')).LoginPage }) },
  {
    element: <Frame />,
    loader: whoIsSignedIn,
    shouldRevalidate: () => false,
    ErrorBoundary: PageFault,
    HydrateFallback: () => <StateView kind="loading" label="Loading the page" />,
    children: [
      {
        ErrorBoundary: PageFault,
        children: [
          { path: '/', element: <Navigate to="/console" replace /> },
          { path: '/console', lazy: async () => ({ Component: (await import('./notices/NoticesPage')).NoticesPage }) },
          { path: '/care', element: <PlainPage title="Self-care" text="Subscribers will see their line, balance and invoices here." /> },
          { path: '*', element: <PlainPage title="Page not found" text="Check the address, or pick a page from the menu." /> },
        ],
      },
    ],
  },
]

export function App({ router }: { router: ReturnType<typeof createBrowserRouter> }) {
  const [client] = useState(() => new QueryClient({ defaultOptions: { queries: { staleTime: FRESH_FOR } } }))
  return (
    <QueryClientProvider client={client}>
      <UiProvider>
        <RouterProvider router={router} />
      </UiProvider>
    </QueryClientProvider>
  )
}
