import type { ComponentType } from 'react'
import type { RouteObject } from 'react-router'
import { LoginPage, ProfilePage } from '@/features/auth'
import { Loading } from '@/shared/ui/Loading'
import { RequireAuth, RequirePermission } from './guards'
import { AppLayout } from './layout/AppLayout'
import { NotFoundPage } from './pages/NotFoundPage'
import { RouteErrorPage } from './pages/RouteErrorPage'

/**
 * A page loaded when first visited: each feature is its own file of the build, so the
 * first visit downloads only what the login and home pages need.
 */
function page<Feature>(load: () => Promise<Feature>, pick: (feature: Feature) => ComponentType) {
  return async () => ({ Component: pick(await load()) })
}

const home = () => import('./pages/HomePage')
const accounts = () => import('@/features/accounts')
const operations = () => import('@/features/operations')
const transactions = () => import('@/features/transactions')
const payments = () => import('@/features/payments')

/** Every page of the dashboard, and who may see it. */
export const routes: RouteObject[] = [
  {
    errorElement: <RouteErrorPage />,
    // Shown while the first page visited is loaded.
    hydrateFallbackElement: <Loading />,
    children: [
      { path: '/login', element: <LoginPage /> },
      {
        element: <RequireAuth />,
        children: [
          {
            element: <AppLayout />,
            children: [
              { index: true, lazy: page(home, (f) => f.HomePage) },
              { path: 'profile', element: <ProfilePage /> },
              {
                element: <RequirePermission anyOf={['ACCOUNT_READ']} />,
                children: [
                  { path: 'holders', lazy: page(accounts, (f) => f.HoldersPage) },
                  {
                    path: 'holders/:holderId',
                    lazy: page(accounts, (f) => f.HolderDetailPage),
                  },
                  {
                    path: 'accounts',
                    lazy: page(accounts, (f) => f.AccountsPage),
                  },
                  {
                    path: 'accounts/:accountId',
                    lazy: page(accounts, (f) => f.AccountDetailPage),
                  },
                ],
              },
              {
                element: (
                  <RequirePermission
                    anyOf={['TRANSFER_EXECUTE', 'DEPOSIT_EXECUTE', 'WITHDRAWAL_EXECUTE']}
                  />
                ),
                children: [
                  {
                    path: 'operations',
                    lazy: page(operations, (f) => f.OperationsPage),
                  },
                ],
              },
              {
                element: <RequirePermission anyOf={['TRANSACTION_READ']} />,
                children: [
                  {
                    path: 'transactions',
                    lazy: page(transactions, (f) => f.TransactionsPage),
                  },
                  {
                    path: 'transactions/:transactionId',
                    lazy: page(transactions, (f) => f.TransactionDetailPage),
                  },
                  {
                    path: 'payments',
                    lazy: page(payments, (f) => f.PaymentsPage),
                  },
                  {
                    path: 'payments/:paymentId',
                    lazy: page(payments, (f) => f.PaymentDetailPage),
                  },
                ],
              },
              {
                element: <RequirePermission anyOf={['PAYMENT_EXECUTE']} />,
                children: [
                  {
                    path: 'payments/new',
                    lazy: page(payments, (f) => f.NewPaymentPage),
                  },
                ],
              },
              { path: '*', element: <NotFoundPage /> },
            ],
          },
        ],
      },
    ],
  },
]
