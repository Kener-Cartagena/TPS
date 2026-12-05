import { describe, expect, it } from 'vitest'
import { ApiError, errorMessage, keepsIdempotencyKey, NETWORK_ERROR } from './problem'

function response(status: number, headers: Record<string, string> = {}) {
  return new Response(null, { status, headers })
}

describe('ApiError.fromResponse', () => {
  it('reads the problem details, the field errors and the extra members', () => {
    const error = ApiError.fromResponse(response(422), {
      status: 422,
      code: 'INSUFFICIENT_FUNDS',
      detail: 'Not enough money.',
      requestId: 'req-42',
      transactionId: 'tx-1',
      errors: [{ field: 'amount', message: 'must be positive' }, { nonsense: true }],
    })

    expect(error.status).toBe(422)
    expect(error.code).toBe('INSUFFICIENT_FUNDS')
    expect(error.detail).toBe('Not enough money.')
    expect(error.requestId).toBe('req-42')
    expect(error.transactionId).toBe('tx-1')
    expect(error.fieldErrors).toEqual([{ field: 'amount', message: 'must be positive' }])
  })

  it('survives a body that is not a problem, using the status and the request id header', () => {
    const error = ApiError.fromResponse(response(502, { 'X-Request-Id': 'req-7' }), 'Bad gateway')

    expect(error.code).toBe('HTTP_502')
    expect(error.requestId).toBe('req-7')
    expect(error.transactionId).toBeUndefined()
  })
})

describe('errorMessage', () => {
  it('speaks plainly for known codes and falls back to the server detail', () => {
    expect(errorMessage(new ApiError({ status: 422, code: 'INSUFFICIENT_FUNDS' }))).toMatch(
      /enough available funds/,
    )
    expect(
      errorMessage(new ApiError({ status: 422, code: 'NEW_CODE', detail: 'Explained.' })),
    ).toBe('Explained.')
    expect(errorMessage(new ApiError({ status: 418, code: 'NEW_CODE' }))).toBe(
      'The request failed (418).',
    )
    expect(errorMessage(ApiError.network(new TypeError('Failed to fetch')))).toMatch(
      /could not be reached/,
    )
    expect(errorMessage(new Error('boom'))).toBe('Something went wrong.')
  })
})

describe('keepsIdempotencyKey', () => {
  it('keeps the key only when the server cannot have settled the operation', () => {
    expect(keepsIdempotencyKey(ApiError.network(null))).toBe(true)
    expect(keepsIdempotencyKey(new ApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }))).toBe(
      true,
    )
    expect(
      keepsIdempotencyKey(new ApiError({ status: 409, code: 'CONCURRENT_MODIFICATION' })),
    ).toBe(true)
  })

  it('renews it after any answer that settled the operation', () => {
    expect(keepsIdempotencyKey(new ApiError({ status: 422, code: 'INSUFFICIENT_FUNDS' }))).toBe(
      false,
    )
    expect(keepsIdempotencyKey(new ApiError({ status: 400, code: 'VALIDATION_FAILED' }))).toBe(
      false,
    )
    expect(keepsIdempotencyKey(new Error('not from the API'))).toBe(false)
    expect(ApiError.network(null).code).toBe(NETWORK_ERROR)
  })
})
