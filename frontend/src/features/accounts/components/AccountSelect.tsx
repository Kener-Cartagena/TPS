import { Select } from '@mantine/core'
import { useState } from 'react'
import type { AccountView, Currency } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { useActiveAccountByNumber, useActiveAccounts } from '../api'

const ACCOUNT_NUMBER = /^[0-9]{12}$/

/**
 * Picks an active account, by number. Optionally only of one currency, or not one account.
 *
 * It offers the first 100 active accounts; a whole account number typed in also finds an
 * account beyond them.
 */
export function AccountSelect({
  label,
  value,
  onChange,
  currency,
  exclude,
  error,
  required,
  clearable,
  placeholder = 'Search by account number',
}: {
  label: string
  value: string | null
  onChange: (account: AccountView | null) => void
  currency?: Currency | undefined
  exclude?: string | null | undefined
  error?: string | undefined
  required?: boolean
  clearable?: boolean
  placeholder?: string
}) {
  const accounts = useActiveAccounts()
  const [search, setSearch] = useState('')
  const typed = search.trim()
  const byNumber = useActiveAccountByNumber(ACCOUNT_NUMBER.test(typed) ? typed : null)
  // The account picked stays an option once its number is no longer the search.
  const [picked, setPicked] = useState<AccountView | null>(null)
  const all = [...(accounts.data ?? []), ...(byNumber.data ?? []), ...(picked ? [picked] : [])]
  const unique = all.filter((account, index) => all.findIndex((a) => a.id === account.id) === index)
  const options = unique.filter(
    (account) =>
      account.id !== exclude && (currency === undefined || account.currency === currency),
  )
  return (
    <Select
      label={label}
      placeholder={accounts.isPending ? 'Loading accounts…' : placeholder}
      searchable
      searchValue={search}
      onSearchChange={setSearch}
      clearable={clearable}
      withAsterisk={required}
      nothingFoundMessage="No active account matches"
      data={options.map((account) => ({
        value: account.id ?? '',
        label: `${account.accountNumber} · ${humanize(account.type)} · ${account.currency}`,
      }))}
      value={value}
      onChange={(id) => {
        const account = options.find((option) => option.id === id) ?? null
        setPicked(account)
        onChange(account)
      }}
      error={error ?? (accounts.isError ? 'The accounts could not be loaded' : undefined)}
    />
  )
}
