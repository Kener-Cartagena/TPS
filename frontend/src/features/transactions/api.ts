import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { invalidateAccounts } from '@/features/accounts'
import { api, unwrap, unwrapResponse, wasReplayed } from '@/shared/api/client'
import { toPage, type TransactionStatus, type TransactionType } from '@/shared/api/types'

export const PAGE_SIZE = 20
const TRANSACTIONS = 'transactions'

export interface TransactionFilters {
  page: number
  size?: number
  accountId?: string | undefined
  type?: TransactionType | undefined
  status?: TransactionStatus | undefined
}

export function useTransactions({ page, size = PAGE_SIZE, ...filters }: TransactionFilters) {
  return useQuery({
    queryKey: [TRANSACTIONS, 'list', { page, size, ...filters }],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/transactions', {
            params: { query: { page, size, ...filters } },
          }),
        ),
      ),
    placeholderData: keepPreviousData,
  })
}

export function useTransaction(transactionId: string) {
  return useQuery({
    queryKey: [TRANSACTIONS, transactionId],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/transactions/{transactionId}', {
          params: { path: { transactionId } },
        }),
      ),
  })
}

export function useStatusHistory(transactionId: string) {
  return useQuery({
    queryKey: [TRANSACTIONS, transactionId, 'status-history'],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/transactions/{transactionId}/status-history', {
          params: { path: { transactionId } },
        }),
      ),
  })
}

export function useReversals(transactionId: string) {
  return useQuery({
    queryKey: [TRANSACTIONS, transactionId, 'reversals'],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/transactions/{transactionId}/reversals', {
          params: { path: { transactionId } },
        }),
      ),
  })
}

/** Undoes a completed transaction with a new, opposite one (ADR 0008). */
export function useReverse(transactionId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ reason, key }: { reason: string; key: string }) => {
      const { data, response } = await unwrapResponse(
        api.POST('/api/v1/transactions/{transactionId}/reversals', {
          params: { path: { transactionId }, header: { 'Idempotency-Key': key } },
          body: { reason },
        }),
      )
      return { transaction: data, replayed: wasReplayed(response) }
    },
    onSettled: async () => {
      await Promise.all([
        invalidateAccounts(queryClient),
        queryClient.invalidateQueries({ queryKey: [TRANSACTIONS] }),
      ])
    },
  })
}
