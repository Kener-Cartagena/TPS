import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { AppProviders } from './AppProviders'
import { routes } from './routes'
import { WakeUpGate } from './WakeUpGate'

const router = createBrowserRouter(routes)

export function App() {
  return (
    <AppProviders>
      <WakeUpGate>
        <RouterProvider router={router} />
      </WakeUpGate>
    </AppProviders>
  )
}
