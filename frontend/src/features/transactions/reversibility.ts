import type { TransactionView } from '@/shared/api/types'

/** Only completed deposits, withdrawals and transfers can be reversed (ADR 0008). */
export function isReversible(transaction: TransactionView): boolean {
  return (
    transaction.status === 'COMPLETED' &&
    (transaction.type === 'DEPOSIT' ||
      transaction.type === 'WITHDRAWAL' ||
      transaction.type === 'TRANSFER')
  )
}
