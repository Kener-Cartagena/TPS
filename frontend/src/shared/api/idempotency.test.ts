import { act, renderHook } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { useIdempotencyKey } from './idempotency'
import { ApiError } from './problem'

describe('useIdempotencyKey', () => {
  it('keeps the key for a retry the server may not have seen, renews it once settled', () => {
    const { result } = renderHook(() => useIdempotencyKey())
    const first = result.current.key
    expect(first).toMatch(/^[0-9a-f-]{36}$/)

    act(() => result.current.settle(ApiError.network(null)))
    expect(result.current.key).toBe(first)

    act(() => result.current.settle(new ApiError({ status: 422, code: 'INSUFFICIENT_FUNDS' })))
    const second = result.current.key
    expect(second).not.toBe(first)

    act(() => result.current.settle())
    expect(result.current.key).not.toBe(second)
  })
})
