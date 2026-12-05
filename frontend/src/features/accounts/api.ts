import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap } from '@/shared/api/client'
import { toPage, type AccountStatus, type Currency } from '@/shared/api/types'

export const PAGE_SIZE = 20

/** Every query of this feature starts with one of these, so a change can refresh them all. */
const HOLDERS = 'holders'
const ACCOUNTS = 'accounts'

export function useHolders(filters: { page: number; documentNumber?: string }) {
  return useQuery({
    queryKey: [HOLDERS, 'list', filters],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/account-holders', {
            params: {
              query: {
                page: filters.page,
                size: PAGE_SIZE,
                documentNumber: filters.documentNumber || undefined,
              },
            },
          }),
        ),
      ),
    placeholderData: keepPreviousData,
  })
}

export function useHolder(holderId: string) {
  return useQuery({
    queryKey: [HOLDERS, holderId],
    queryFn: () =>
      unwrap(api.GET('/api/v1/account-holders/{holderId}', { params: { path: { holderId } } })),
  })
}

export interface RegisterHolder {
  fullName: string
  holderType: 'PERSON' | 'BUSINESS'
  documentType: 'DNI' | 'RTN' | 'PASSPORT'
  documentNumber: string
}

export function useRegisterHolder() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (holder: RegisterHolder) =>
      unwrap(api.POST('/api/v1/account-holders', { body: holder })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [HOLDERS] }),
  })
}

export function useAccounts(filters: { page: number; holderId?: string; status?: AccountStatus }) {
  return useQuery({
    queryKey: [ACCOUNTS, 'list', filters],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/accounts', {
            params: {
              query: {
                page: filters.page,
                size: PAGE_SIZE,
                holderId: filters.holderId,
                status: filters.status,
              },
            },
          }),
        ),
      ),
    placeholderData: keepPreviousData,
  })
}

/**
 * Active accounts to choose from in a form: the first 100, sorted by number. Enough for
 * this version; a search by number would replace it for many accounts.
 */
export function useActiveAccounts() {
  return useQuery({
    queryKey: [ACCOUNTS, 'active'],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/accounts', {
            params: { query: { status: 'ACTIVE', size: 100 } },
          }),
        ),
      ).items,
  })
}

/** The active account with this number: one the first page of active accounts may not hold. */
export function useActiveAccountByNumber(accountNumber: string | null) {
  return useQuery({
    queryKey: [ACCOUNTS, 'active', accountNumber],
    enabled: accountNumber !== null,
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/accounts', {
            params: { query: { status: 'ACTIVE', accountNumber: accountNumber ?? '' } },
          }),
        ),
      ).items,
  })
}

export function useAccount(accountId: string) {
  return useQuery({
    queryKey: [ACCOUNTS, accountId],
    queryFn: () =>
      unwrap(api.GET('/api/v1/accounts/{accountId}', { params: { path: { accountId } } })),
  })
}

export function useAccountBalance(accountId: string) {
  return useQuery({
    queryKey: [ACCOUNTS, accountId, 'balance'],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/accounts/{accountId}/balance', {
          params: { path: { accountId } },
        }),
      ),
  })
}

export function useAccountEntries(accountId: string, page: number) {
  return useQuery({
    queryKey: [ACCOUNTS, accountId, 'entries', page],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/accounts/{accountId}/entries', {
            params: { path: { accountId }, query: { page, size: PAGE_SIZE } },
          }),
        ),
      ),
    placeholderData: keepPreviousData,
  })
}

export function useAccountStatusHistory(accountId: string) {
  return useQuery({
    queryKey: [ACCOUNTS, accountId, 'status-history'],
    queryFn: async () =>
      toPage(
        await unwrap(
          api.GET('/api/v1/accounts/{accountId}/status-history', {
            params: { path: { accountId }, query: { size: 100 } },
          }),
        ),
      ).items,
  })
}

export interface OpenAccount {
  holderId: string
  type: 'SAVINGS' | 'CHECKING'
  currency: Currency
}

export function useOpenAccount() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (account: OpenAccount) => unwrap(api.POST('/api/v1/accounts', { body: account })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ACCOUNTS] }),
  })
}

export function useChangeAccountStatus(accountId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (change: { status: AccountStatus; reason: string }) =>
      unwrap(
        api.PUT('/api/v1/accounts/{accountId}/status', {
          params: { path: { accountId } },
          body: change,
        }),
      ),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ACCOUNTS] }),
  })
}

/** Balances and movements change when money moves: refresh them after an operation. */
export function invalidateAccounts(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({ queryKey: [ACCOUNTS] })
}
