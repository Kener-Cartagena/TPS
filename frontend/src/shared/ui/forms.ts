import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { ApiError } from '@/shared/api/problem'

/**
 * Puts the API's validation errors (VALIDATION_FAILED) on the fields of a form.
 * Returns whether any was placed, so the caller knows whether to show a general error too.
 */
export function applyFieldErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  fields: readonly Path<T>[],
): boolean {
  if (!(error instanceof ApiError)) {
    return false
  }
  let applied = false
  for (const { field, message } of error.fieldErrors) {
    const name = fields.find((candidate) => candidate === field)
    if (name) {
      setError(name, { type: 'server', message })
      applied = true
    }
  }
  return applied
}
