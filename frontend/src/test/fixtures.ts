import type {
  AccountBalanceView,
  AccountHolderView,
  AccountView,
  PaymentView,
  Role,
  TransactionView,
} from '@/shared/api/types'
import { sessionFromToken, type Session } from '@/shared/auth/session'

const USERS: Record<Role, { id: string; username: string }> = {
  OPERATOR: { id: '00000000-0000-4000-8000-000000000001', username: 'operator.demo' },
  AUDITOR: { id: '00000000-0000-4000-8000-000000000002', username: 'auditor.demo' },
  SYSTEM_ADMIN: { id: '00000000-0000-4000-8000-000000000003', username: 'admin' },
}

function base64Url(value: object): string {
  return btoa(JSON.stringify(value)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

/** A token shaped like the ones TPS issues (unsigned: the dashboard never verifies them). */
export function tokenFor(role: Role, expiresInSeconds = 1800): string {
  const user = USERS[role]
  const exp = Math.floor(Date.now() / 1000) + expiresInSeconds
  return `${base64Url({ alg: 'HS256' })}.${base64Url({ sub: user.id, username: user.username, role, exp })}.signature`
}

export function tokenResponse(role: Role, expiresInSeconds = 1800) {
  return {
    accessToken: tokenFor(role, expiresInSeconds),
    tokenType: 'Bearer',
    expiresIn: expiresInSeconds,
    expiresAt: new Date(Date.now() + expiresInSeconds * 1000).toISOString(),
  }
}

export function sessionFor(role: Role, expiresInSeconds = 1800): Session {
  const session = sessionFromToken(tokenResponse(role, expiresInSeconds))
  if (!session) {
    throw new Error('fixture token is not valid')
  }
  return session
}

export const HOLDER: AccountHolderView = {
  id: '10000000-0000-4000-8000-000000000001',
  fullName: 'Ana López',
  holderType: 'PERSON',
  documentType: 'DNI',
  documentNumber: '0801199012345',
  createdAt: '2026-12-01T10:00:00Z',
}

export const ACCOUNT: AccountView = {
  id: '20000000-0000-4000-8000-000000000001',
  accountNumber: '100000000017',
  holderId: HOLDER.id,
  type: 'SAVINGS',
  currency: 'HNL',
  status: 'ACTIVE',
  openedAt: '2026-12-01T10:05:00Z',
}

export const OTHER_ACCOUNT: AccountView = {
  ...ACCOUNT,
  id: '20000000-0000-4000-8000-000000000002',
  accountNumber: '100000000025',
  type: 'CHECKING',
}

export const USD_ACCOUNT: AccountView = {
  ...ACCOUNT,
  id: '20000000-0000-4000-8000-000000000003',
  accountNumber: '100000000033',
  currency: 'USD',
}

export const BALANCE: AccountBalanceView = {
  accountId: ACCOUNT.id,
  accountNumber: ACCOUNT.accountNumber,
  currency: 'HNL',
  ledgerBalance: '1500.00',
  availableBalance: '1350.00',
  asOf: '2026-12-04T12:00:00Z',
}

export const TRANSFER: TransactionView = {
  id: '30000000-0000-4000-8000-000000000001',
  type: 'TRANSFER',
  status: 'COMPLETED',
  amount: '250.00',
  currency: 'HNL',
  sourceAccountId: ACCOUNT.id,
  destinationAccountId: OTHER_ACCOUNT.id,
  description: 'Rent',
  createdBy: USERS.OPERATOR.id,
  createdAt: '2026-12-04T11:00:00Z',
  processedAt: '2026-12-04T11:00:00Z',
}

export const PAYMENT: PaymentView = {
  id: '40000000-0000-4000-8000-000000000001',
  status: 'PENDING',
  amount: '150.00',
  currency: 'HNL',
  sourceAccountId: ACCOUNT.id,
  beneficiary: { name: 'Water Company', accountNumber: 'HN00BANK00009002' },
  provider: 'simulator',
  attempts: 1,
  nextAttemptAt: '2026-12-04T11:01:00Z',
  retriesExhausted: false,
  createdAt: '2026-12-04T11:00:00Z',
}
