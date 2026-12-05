import { useMutation, useQueryClient } from '@tanstack/react-query'
import { invalidateAccounts } from '@/features/accounts'
import { api, unwrapResponse, wasReplayed } from '@/shared/api/client'
import type { Currency, TransactionView } from '@/shared/api/types'

/** What a money operation ended with: the transaction, and whether it was a replay. */
export interface OperationResult {
  transaction: TransactionView
  replayed: boolean
}

export interface CashOperation {
  accountId: string
  amount: string
  currency: Currency
  description?: string | undefined
}

export interface Transfer {
  sourceAccountId: string
  destinationAccountId: string
  amount: string
  currency: Currency
  description?: string | undefined
}

type Operation =
  | { kind: 'DEPOSIT'; body: CashOperation }
  | { kind: 'WITHDRAWAL'; body: CashOperation }
  | { kind: 'TRANSFER'; body: Transfer }

/**
 * Moves money. Every call carries the form's Idempotency-Key, so a retry after a lost
 * answer gets the first result instead of moving the money twice (useIdempotencyKey).
 */
export function useMoneyOperation() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ operation, key }: { operation: Operation; key: string }) => {
      const header = { 'Idempotency-Key': key }
      const call =
        operation.kind === 'DEPOSIT'
          ? api.POST('/api/v1/deposits', { params: { header }, body: operation.body })
          : operation.kind === 'WITHDRAWAL'
            ? api.POST('/api/v1/withdrawals', {
                params: { header },
                body: operation.body,
              })
            : api.POST('/api/v1/transfers', { params: { header }, body: operation.body })
      const { data, response } = await unwrapResponse(call)
      return { transaction: data, replayed: wasReplayed(response) } satisfies OperationResult
    },
    // A rejected operation is recorded too (as REJECTED): refresh after any outcome.
    onSettled: async () => {
      await Promise.all([
        invalidateAccounts(queryClient),
        queryClient.invalidateQueries({ queryKey: ['transactions'] }),
      ])
    },
  })
}

export type { Operation }
