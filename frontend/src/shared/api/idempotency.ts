import { useCallback, useState } from 'react'
import { keepsIdempotencyKey } from './problem'

/**
 * The Idempotency-Key of one money operation (docs/api-conventions.md#idempotency).
 *
 * A form gets a key when it opens and sends it with every attempt of the same operation,
 * so a retry after a lost answer is never processed twice. Once the server settled the
 * operation (any answer but those of {@link keepsIdempotencyKey}), the next submit is a
 * new operation and gets a new key.
 */
export function useIdempotencyKey() {
  const [key, setKey] = useState(newKey)

  /** Call when an attempt ended: success, or the error it ended with. */
  const settle = useCallback((error?: unknown) => {
    if (error === undefined || !keepsIdempotencyKey(error)) {
      setKey(newKey())
    }
  }, [])

  return { key, settle }
}

function newKey(): string {
  return crypto.randomUUID()
}
