import { useCallback } from 'react'
import { useSearchParams } from 'react-router'

/**
 * The page and filters of a list, kept in the URL (?page=2&status=ACTIVE): a list can be
 * reloaded, linked to, and comes back as it was with the browser's back button.
 */
export function useListParams<Filter extends string>(filterNames: readonly Filter[]) {
  const [params, setParams] = useSearchParams()

  const page = Math.max(0, Number(params.get('page') ?? 0) || 0)
  const filters = Object.fromEntries(
    filterNames.map((name) => [name, params.get(name) ?? undefined]),
  ) as Record<Filter, string | undefined>

  const setPage = useCallback(
    (next: number) =>
      setParams((current) => {
        const updated = new URLSearchParams(current)
        if (next > 0) {
          updated.set('page', String(next))
        } else {
          updated.delete('page')
        }
        return updated
      }),
    [setParams],
  )

  /** A new filter starts the list over from its first page. */
  const setFilter = useCallback(
    (name: Filter, value: string | null | undefined) =>
      setParams((current) => {
        const updated = new URLSearchParams(current)
        if (value) {
          updated.set(name, value)
        } else {
          updated.delete(name)
        }
        updated.delete('page')
        return updated
      }),
    [setParams],
  )

  const clearFilters = useCallback(
    () =>
      setParams((current) => {
        const updated = new URLSearchParams(current)
        filterNames.forEach((name) => updated.delete(name))
        updated.delete('page')
        return updated
      }),
    [setParams, filterNames],
  )

  return { page, filters, setPage, setFilter, clearFilters }
}
