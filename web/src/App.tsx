import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ConfigProvider } from 'antd'
import { useState } from 'react'
import { Navigate, RouterProvider, type createBrowserRouter, type RouteObject } from 'react-router'
import { NoticesPage } from './notices/NoticesPage'
import { PlainPage, Shell } from './shell/Shell'

const READABLE_COLORS = {
  colorPrimary: '#0958d9',
  colorPrimaryHover: '#003eb3',
  colorError: '#cf1322',
  colorTextDescription: '#595959',
}

export const routes: RouteObject[] = [
  {
    element: <Shell />,
    children: [
      { path: '/', element: <Navigate to="/console" replace /> },
      { path: '/console', element: <NoticesPage /> },
      { path: '/care', element: <PlainPage title="Self-care" text="Subscribers will see their line, balance and invoices here." /> },
      { path: '*', element: <PlainPage title="Page not found" text="Check the address, or pick a page from the menu." /> },
    ],
  },
]

export function App({ router }: { router: ReturnType<typeof createBrowserRouter> }) {
  const [client] = useState(() => new QueryClient())
  return (
    <QueryClientProvider client={client}>
      <ConfigProvider theme={{ token: READABLE_COLORS }}>
        <RouterProvider router={router} />
      </ConfigProvider>
    </QueryClientProvider>
  )
}
