import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useState } from 'react'
import { Navigate, RouterProvider, useRouteError, type createBrowserRouter, type RouteObject } from 'react-router'
import { RequestFailed } from './api/request'
import { SIGNED_IN } from './session/person'
import { CareShell, Home, Needs, OutsideTheShell, SignedIn, StaffShell, whoIsSignedIn } from './session/Shells'
import { PageHeader, StateView, UiProvider } from './ui'

const FRESH_FOR = 30_000
const TRIES_AGAIN = 3
const SERVER_FAULT = 500

const gallery: RouteObject[] =
  import.meta.env.MODE === 'production' ? [] : [{ path: '/dev/ui/:part?', lazy: async () => ({ Component: (await import('./gallery/Gallery')).Gallery }) }]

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
    id: SIGNED_IN,
    element: <SignedIn />,
    loader: whoIsSignedIn,
    shouldRevalidate: () => false,
    ErrorBoundary: () => (
      <OutsideTheShell>
        <PageFault />
      </OutsideTheShell>
    ),
    HydrateFallback: () => <StateView kind="loading" label="Loading the page" />,
    children: [
      {
        element: <StaffShell />,
        children: [
          {
            ErrorBoundary: PageFault,
            children: [
              { path: '/', element: <Navigate to="/console" replace /> },
              { path: '/console', element: <Home /> },
              {
                element: <Needs permission="customer.read" />,
                children: [
                  { path: '/console/customers', lazy: async () => ({ Component: (await import('./customers/CustomersPage')).CustomersPage }) },
                  { path: '/console/customers/:id', lazy: async () => ({ Component: (await import('./customers/CustomerPage')).CustomerPage }) },
                  { path: '/console/subscriptions/:id', lazy: async () => ({ Component: (await import('./lines/LinePage')).LinePage }) },
                  {
                    path: '/console/accounts/:id/notifications',
                    lazy: async () => ({ Component: (await import('./messages/MessagesPage')).MessagesPage }),
                  },
                ],
              },
              {
                element: <Needs permission="customer.write" />,
                children: [
                  { path: '/console/customers/new', lazy: async () => ({ Component: (await import('./customers/NewCustomerPage')).NewCustomerPage }) },
                ],
              },
              {
                element: <Needs permission="order.read" />,
                children: [
                  { path: '/console/orders', lazy: async () => ({ Component: (await import('./orders/OrdersPage')).OrdersPage }) },
                  { path: '/console/orders/:id', lazy: async () => ({ Component: (await import('./orders/OrderPage')).OrderPage }) },
                  { path: '/console/fallout/:id', lazy: async () => ({ Component: (await import('./fallout/CasePage')).CasePage }) },
                ],
              },
              {
                element: <Needs permission="order.fallout.resolve" />,
                children: [{ path: '/console/fallout', lazy: async () => ({ Component: (await import('./fallout/FalloutPage')).FalloutPage }) }],
              },
              {
                element: <Needs permission="usage.read" />,
                children: [
                  { path: '/console/accounts/:id/sessions', lazy: async () => ({ Component: (await import('./usage/SessionsPage')).SessionsPage }) },
                ],
              },
              {
                element: <Needs permission="usage.unfunded.read" />,
                children: [
                  { path: '/console/charging/unfunded', lazy: async () => ({ Component: (await import('./usage/UnfundedPage')).UnfundedPage }) },
                  { path: '/console/charging/rerating', lazy: async () => ({ Component: (await import('./usage/ReratingPage')).ReratingPage }) },
                ],
              },
              {
                element: <Needs permission="usage.correct" />,
                children: [
                  { path: '/console/charging/rerating/new', lazy: async () => ({ Component: (await import('./usage/NewReratingPage')).NewReratingPage }) },
                ],
              },
              {
                element: <Needs permission="mediation.operate" />,
                children: [{ path: '/console/mediation', lazy: async () => ({ Component: (await import('./mediation/MediationPage')).MediationPage }) }],
              },
              {
                element: <Needs permission="mediation.discard.approve" />,
                children: [{ path: '/console/mediation/discards', lazy: async () => ({ Component: (await import('./mediation/DiscardsPage')).DiscardsPage }) }],
              },
              {
                element: <Needs permission="balance.adjust.approve" />,
                children: [{ path: '/console/approvals', lazy: async () => ({ Component: (await import('./balances/ApprovalsPage')).ApprovalsPage }) }],
              },
              {
                element: <Needs permission="order.create" />,
                children: [
                  { path: '/console/orders/new', lazy: async () => ({ Component: (await import('./orders/NewOrderPage')).NewOrderPage }) },
                  { path: '/console/resources/numbers', lazy: async () => ({ Component: (await import('./lines/StockPages')).NumbersPage }) },
                  { path: '/console/resources/sims', lazy: async () => ({ Component: (await import('./lines/StockPages')).SimsPage }) },
                ],
              },
              {
                element: <Needs permission="catalog.read" />,
                children: [
                  { path: '/console/catalog', lazy: async () => ({ Component: (await import('./catalog/CatalogPage')).CatalogPage }) },
                  { path: '/console/catalog/:id', lazy: async () => ({ Component: (await import('./catalog/OfferPage')).OfferPage }) },
                ],
              },
              {
                element: <Needs permission="catalog.write" />,
                children: [{ path: '/console/catalog/new', lazy: async () => ({ Component: (await import('./catalog/NewOfferPage')).NewOfferPage }) }],
              },
              {
                element: <Needs permission="user.manage" />,
                children: [
                  { path: '/console/users', lazy: async () => ({ Component: (await import('./users/UsersPage')).UsersPage }) },
                  { path: '/console/users/new', lazy: async () => ({ Component: (await import('./users/NewUserPage')).NewUserPage }) },
                ],
              },
              {
                element: <Needs permission="template.manage" />,
                children: [
                  { path: '/console/settings/templates', lazy: async () => ({ Component: (await import('./messages/TemplatesPage')).TemplatesPage }) },
                ],
              },
              {
                element: <Needs permission="audit.read" />,
                children: [{ path: '/console/audit', lazy: async () => ({ Component: (await import('./audit/AuditPage')).AuditPage }) }],
              },
              {
                element: <Needs permission="ops.deadletter" />,
                children: [{ path: '/console/ops/dead-letters', lazy: async () => ({ Component: (await import('./ops/DeadLettersPage')).DeadLettersPage }) }],
              },
              { path: '*', element: <PlainPage title="Page not found" text="Check the address, or pick a page from the menu." /> },
            ],
          },
        ],
      },
      {
        element: <CareShell />,
        children: [
          {
            ErrorBoundary: PageFault,
            children: [{ path: '/care', element: <PlainPage title="Self-care" text="Subscribers will see their line, balance and invoices here." /> }],
          },
        ],
      },
    ],
  },
]

function isWorthAnotherTry(failures: number, thrown: Error) {
  const refused = thrown instanceof RequestFailed && (thrown.status ?? SERVER_FAULT) < SERVER_FAULT
  return !refused && failures < TRIES_AGAIN
}

export function App({ router }: { router: ReturnType<typeof createBrowserRouter> }) {
  const [client] = useState(() => new QueryClient({ defaultOptions: { queries: { staleTime: FRESH_FOR, retry: isWorthAnotherTry } } }))
  return (
    <QueryClientProvider client={client}>
      <UiProvider>
        <RouterProvider router={router} />
      </UiProvider>
    </QueryClientProvider>
  )
}
