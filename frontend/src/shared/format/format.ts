import type { Currency } from '@/shared/api/types'

/**
 * Amounts stay decimal strings from the API to the screen: they are formatted, never
 * converted to binary floating point (docs/api-conventions.md#data-types).
 */
export function formatMoney(amount: string | undefined, currency: Currency | undefined): string {
  if (amount === undefined) {
    return '—'
  }
  if (!currency) {
    return amount
  }
  return new Intl.NumberFormat('en-US', { style: 'currency', currency }).format(
    amount as Intl.StringNumericLiteral,
  )
}

/** A moment of the API (UTC) in the reader's time zone. */
export function formatDateTime(value: string | undefined): string {
  if (!value) {
    return '—'
  }
  return new Intl.DateTimeFormat('en-US', { dateStyle: 'medium', timeStyle: 'medium' }).format(
    new Date(value),
  )
}

/** `SAVINGS` → `Savings`, `SYSTEM_ADMIN` → `System admin`. */
export function humanize(value: string | undefined): string {
  if (!value) {
    return '—'
  }
  const words = value.toLowerCase().replace(/_/g, ' ')
  return words.charAt(0).toUpperCase() + words.slice(1)
}

/** The first characters of an id: enough to tell rows apart. */
export function shortId(id: string | undefined): string {
  return id ? id.slice(0, 8) : '—'
}

/** minutes:seconds */
export function formatCountdown(milliseconds: number): string {
  const seconds = Math.ceil(milliseconds / 1000)
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}

/** A positive amount with at most two decimals, as the API accepts it. */
export const AMOUNT_PATTERN = /^(?!0+(\.0{1,2})?$)[0-9]{1,17}(\.[0-9]{1,2})?$/
