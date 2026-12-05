import { z } from 'zod'
import { AMOUNT_PATTERN } from '@/shared/format/format'

export const amount = z
  .string()
  .trim()
  .regex(AMOUNT_PATTERN, 'A positive amount with at most 2 decimals, e.g. 1250.50')

export const description = z.string().trim().max(200, 'At most 200 characters')

/** An empty description is left out: the API refuses a blank one. */
export function optional(text: string): string | undefined {
  return text.trim() === '' ? undefined : text.trim()
}
