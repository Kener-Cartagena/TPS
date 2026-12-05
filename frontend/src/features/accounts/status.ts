import type { AccountStatus, AccountView } from '@/shared/api/types'

/** Where an account can go from each status (backend AccountStatus): closing is final. */
export const NEXT_STATUSES: Readonly<Record<AccountStatus, readonly AccountStatus[]>> = {
  ACTIVE: ['SUSPENDED', 'CLOSED'],
  SUSPENDED: ['ACTIVE', 'CLOSED'],
  CLOSED: [],
}

export function canChangeStatus(account: AccountView): boolean {
  return account.status !== undefined && NEXT_STATUSES[account.status].length > 0
}
