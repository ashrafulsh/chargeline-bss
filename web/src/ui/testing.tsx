import { render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { UiProvider } from './UiProvider'

export function show(part: ReactNode, path = '/') {
  const router = createMemoryRouter([{ path: '*', element: part }], { initialEntries: [path] })
  const view = render(
    <UiProvider locale="en-GB" zone="Europe/Berlin" user="maria">
      <RouterProvider router={router} />
    </UiProvider>,
  )
  return { ...view, address: () => router.state.location.search, back: () => router.navigate(-1) }
}
