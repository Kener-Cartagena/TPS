/**
 * Errors of the API: RFC 9457 problem details with a stable `code` (docs/api-conventions.md).
 * The dashboard branches on the code, never on the text.
 */

export interface FieldError {
  field: string
  message: string
}

/** Code of a request that got no answer at all (offline, DNS, CORS refused, timeout). */
export const NETWORK_ERROR = 'NETWORK_ERROR'

export class ApiError extends Error {
  /** HTTP status; 0 when no response arrived. */
  readonly status: number
  readonly code: string
  readonly detail: string | undefined
  readonly requestId: string | undefined
  readonly fieldErrors: FieldError[]
  /** Members beyond the standard ones, e.g. `transactionId` of a rejected operation. */
  readonly properties: Readonly<Record<string, unknown>>

  constructor(init: {
    status: number
    code: string
    detail?: string | undefined
    requestId?: string | undefined
    fieldErrors?: FieldError[]
    properties?: Record<string, unknown>
  }) {
    super(init.detail ?? init.code)
    this.name = 'ApiError'
    this.status = init.status
    this.code = init.code
    this.detail = init.detail
    this.requestId = init.requestId
    this.fieldErrors = init.fieldErrors ?? []
    this.properties = init.properties ?? {}
  }

  static fromResponse(response: Response, body: unknown): ApiError {
    const problem = isRecord(body) ? body : {}
    return new ApiError({
      status: response.status,
      code: typeof problem.code === 'string' ? problem.code : `HTTP_${response.status}`,
      detail: typeof problem.detail === 'string' ? problem.detail : undefined,
      requestId:
        typeof problem.requestId === 'string'
          ? problem.requestId
          : (response.headers.get('X-Request-Id') ?? undefined),
      fieldErrors: Array.isArray(problem.errors) ? problem.errors.filter(isFieldError) : [],
      properties: problem,
    })
  }

  static network(cause: unknown): ApiError {
    const error = new ApiError({
      status: 0,
      code: NETWORK_ERROR,
      detail: 'The server could not be reached.',
    })
    error.cause = cause
    return error
  }

  /** The id of the transaction a rejected operation recorded, if any. */
  get transactionId(): string | undefined {
    const id = this.properties.transactionId
    return typeof id === 'string' ? id : undefined
  }
}

/** What to tell a person, by error code. Unknown codes fall back to the server's detail. */
const MESSAGES: Record<string, string> = {
  [NETWORK_ERROR]: 'The server could not be reached. Check your connection and try again.',
  AUTHENTICATION_REQUIRED: 'Your session has expired. Sign in again.',
  INVALID_CREDENTIALS: 'Wrong username or password, or the user is locked or disabled.',
  RATE_LIMITED: 'Too many attempts. Wait a minute and try again.',
  ACCESS_DENIED: 'Your role does not allow this operation.',
  VALIDATION_FAILED: 'Some fields are not valid.',
  SERVICE_UNAVAILABLE: 'The service is temporarily unavailable. Try again in a few seconds.',
  CONCURRENT_MODIFICATION: 'The account is busy with another operation. Try again.',
  INTERNAL_ERROR: 'Something went wrong on the server.',
  IDEMPOTENCY_KEY_REUSED:
    'An earlier attempt with different data may already have been processed. Check the transactions before trying again.',
  INSUFFICIENT_FUNDS: 'The account does not have enough available funds.',
  CURRENCY_MISMATCH: 'The currencies of the accounts and the amount must match.',
  ACCOUNT_SUSPENDED: 'The account is suspended.',
  ACCOUNT_CLOSED: 'The account is closed.',
  ACCOUNT_HAS_BALANCE: 'An account with money in it cannot be closed.',
  INVALID_STATUS_TRANSITION: 'The account cannot change to that status.',
  ACCOUNT_HOLDER_ALREADY_EXISTS: 'A holder with that document is already registered.',
  TRANSACTION_ALREADY_REVERSED: 'The transaction has already been reversed.',
  TRANSACTION_NOT_REVERSIBLE: 'This transaction cannot be reversed.',
  PAYMENT_DECLINED: 'The payment provider declined the payment.',
  PAYMENT_PROVIDER_FAILED: 'The payment provider failed. The money was not paid.',
  CURRENT_PASSWORD_INCORRECT: 'The current password is not correct.',
  PASSWORD_POLICY_VIOLATION: 'The new password does not meet the password policy.',
}

/** A message for any error a request can end with. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return MESSAGES[error.code] ?? error.detail ?? `The request failed (${error.status}).`
  }
  return 'Something went wrong.'
}

/**
 * Whether a money operation may be retried with the same Idempotency-Key. Only when the
 * server cannot have processed it: no answer arrived (it may have been processed, and the
 * same key makes the retry safe), the database was unavailable, or the accounts were busy
 * (both roll everything back and leave the key free, ADR 0007). After any other answer the
 * operation is settled, and a new attempt is a new operation with a new key.
 */
export function keepsIdempotencyKey(error: unknown): boolean {
  if (!(error instanceof ApiError)) {
    return false
  }
  return (
    error.status === 0 ||
    error.code === 'SERVICE_UNAVAILABLE' ||
    error.code === 'CONCURRENT_MODIFICATION'
  )
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isFieldError(value: unknown): value is FieldError {
  return isRecord(value) && typeof value.field === 'string' && typeof value.message === 'string'
}
