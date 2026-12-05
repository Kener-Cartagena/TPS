/**
 * The API's types, under the names the dashboard uses. All come from the generated
 * contract, so a change of the API that breaks the dashboard breaks its build.
 */
import type {
  AccountView,
  PaymentAttemptView,
  TransactionView,
  UserView,
} from './generated/openapi'

export type {
  AccountBalanceView,
  AccountEntryView,
  AccountHolderView,
  AccountStatusChangeView,
  AccountView,
  PageMetadata,
  PaymentAttemptView,
  PaymentView,
  TokenResponse,
  TransactionStatusChangeView,
  TransactionView,
  UserView,
} from './generated/openapi'

export {
  accountHolderViewDocumentTypeValues as DOCUMENT_TYPES,
  accountHolderViewHolderTypeValues as HOLDER_TYPES,
  accountViewCurrencyValues as CURRENCIES,
  accountViewStatusValues as ACCOUNT_STATUSES,
  accountViewTypeValues as ACCOUNT_TYPES,
  transactionViewStatusValues as TRANSACTION_STATUSES,
  transactionViewTypeValues as TRANSACTION_TYPES,
} from './generated/openapi'

export type Currency = NonNullable<AccountView['currency']>
export type AccountStatus = NonNullable<AccountView['status']>
export type TransactionStatus = NonNullable<TransactionView['status']>
export type TransactionType = NonNullable<TransactionView['type']>
export type AttemptOutcome = NonNullable<PaymentAttemptView['outcome']>
export type Role = NonNullable<UserView['role']>

/** A page of a list (Spring Data's format, docs/api-conventions.md#pagination). */
export interface Page<T> {
  items: T[]
  number: number
  totalPages: number
  totalElements: number
}

/** The page the API returned, with no optional members left. */
export function toPage<T>(paged: {
  content?: T[]
  page?: { number: number; totalPages: number; totalElements: number }
}): Page<T> {
  return {
    items: paged.content ?? [],
    number: paged.page?.number ?? 0,
    totalPages: paged.page?.totalPages ?? 0,
    totalElements: paged.page?.totalElements ?? 0,
  }
}
