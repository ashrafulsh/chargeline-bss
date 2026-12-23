import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useState } from 'react'
import { Navigate, Outlet, RouterProvider, useRouteError, type createBrowserRouter, type RouteObject } from 'react-router'
import { AppFrame, PageHeader, StateView, UiProvider } from './ui'

const FRESH_FOR = 30_000

const TASKS = [
  { to: '/console', label: 'Service notices' },
  { to: '/care', label: 'Self-care' },
]

const gallery: RouteObject[] =
  import.meta.env.MODE === 'production' ? [] : [{ path: '/dev/ui/:part?', lazy: async () => ({ Component: (await import('./gallery/Gallery')).Gallery }) }]

function Frame() {
  return (
    <AppFrame tasks={TASKS}>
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
  {
    element: <Frame />,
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
