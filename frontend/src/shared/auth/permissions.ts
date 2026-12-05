import type { Role } from '@/shared/api/types'

/**
 * What each role may do: the same table as the backend's Role.java (docs/security.md).
 * The dashboard only uses it to hide what a user cannot do; the API checks every request
 * anyway. A test compares it with Role.java, so they cannot drift apart.
 */
export const PERMISSIONS = [
  'USER_READ',
  'USER_MANAGE',
  'ACCOUNT_READ',
  'ACCOUNT_MANAGE',
  'LEDGER_READ',
  'TRANSACTION_READ',
  'DEPOSIT_EXECUTE',
  'WITHDRAWAL_EXECUTE',
  'TRANSFER_EXECUTE',
  'REVERSAL_EXECUTE',
  'PAYMENT_EXECUTE',
  'RECONCILIATION_RUN',
  'RECONCILIATION_READ',
  'AUDIT_READ',
] as const

export type Permission = (typeof PERMISSIONS)[number]

export const ROLE_PERMISSIONS: Readonly<Record<Role, ReadonlySet<Permission>>> = {
  SYSTEM_ADMIN: new Set(['USER_READ', 'USER_MANAGE']),
  OPERATOR: new Set([
    'ACCOUNT_READ',
    'ACCOUNT_MANAGE',
    'TRANSACTION_READ',
    'DEPOSIT_EXECUTE',
    'WITHDRAWAL_EXECUTE',
    'TRANSFER_EXECUTE',
    'REVERSAL_EXECUTE',
    'PAYMENT_EXECUTE',
    'RECONCILIATION_RUN',
    'RECONCILIATION_READ',
  ]),
  AUDITOR: new Set([
    'USER_READ',
    'ACCOUNT_READ',
    'LEDGER_READ',
    'TRANSACTION_READ',
    'RECONCILIATION_READ',
    'AUDIT_READ',
  ]),
}

export function hasPermission(role: Role | undefined, permission: Permission): boolean {
  return role !== undefined && ROLE_PERMISSIONS[role].has(permission)
}

export const ROLE_LABELS: Readonly<Record<Role, string>> = {
  SYSTEM_ADMIN: 'Administrator',
  OPERATOR: 'Operator',
  AUDITOR: 'Auditor',
}
