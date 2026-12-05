import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { invalidateAccounts } from '@/features/accounts'
import { api, unwrap, unwrapResponse, wasReplayed } from '@/shared/api/client'
import { toPage, type Currency, type PaymentView, type TransactionStatus } from '@/shared/api/types'

export const PAGE_SIZE = 20
const PAYMENTS = 'payments'

/** While the provider has not answered for good, the page keeps checking. */
export const PENDING_REFRESH_MS = 5000

export function isAwaitingProvider(payment: PaymentView | undefined): boolean {
  return payment?.status === 'PENDING' || payment?.status === 'PROCESSING'
}

export function usePayments(filters: {
  page: number
  size?: number
  status?: TransactionStatus | undefined
  accountId?: string | undefined
}) {
  const { page, size = PAGE_SIZE, ...query } = filters
  return useQuery({
    queryKey: [PAYMENTS, 'list', filters],
    queryFn: async () =>
      toPage(
        await unwrap(api.GET('/api/v1/payments', { params: { query: { page, size, ...query } } })),
      ),
    placeholderData: keepPreviousData,
  })
}

export function usePayment(paymentId: string) {
  return useQuery({
    queryKey: [PAYMENTS, paymentId],
    queryFn: () =>
      unwrap(api.GET('/api/v1/payments/{paymentId}', { params: { path: { paymentId } } })),
    refetchInterval: (query) => (isAwaitingProvider(query.state.data) ? PENDING_REFRESH_MS : false),
  })
}

export function useAttempts(paymentId: string, awaitingProvider: boolean) {
  return useQuery({
    queryKey: [PAYMENTS, paymentId, 'attempts'],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/payments/{paymentId}/attempts', {
          params: { path: { paymentId } },
        }),
      ),
    refetchInterval: awaitingProvider ? PENDING_REFRESH_MS : false,
  })
}

export interface NewPayment {
  sourceAccountId: string
  amount: string
  currency: Currency
  description?: string | undefined
  beneficiary: { name: string; accountNumber: string }
}

/** Pays a beneficiary outside TPS through the provider (ADR 0009). */
export function useCreatePayment() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ payment, key }: { payment: NewPayment; key: string }) => {
      const { data, response } = await unwrapResponse(
        api.POST('/api/v1/payments', {
          params: { header: { 'Idempotency-Key': key } },
          body: payment,
        }),
      )
      return { payment: data, replayed: wasReplayed(response) }
    },
    onSettled: async () => {
      await Promise.all([
        invalidateAccounts(queryClient),
        queryClient.invalidateQueries({ queryKey: [PAYMENTS] }),
        queryClient.invalidateQueries({ queryKey: ['transactions'] }),
      ])
    },
  })
}
