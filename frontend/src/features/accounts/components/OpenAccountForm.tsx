import { Button, SegmentedControl, Stack, Text } from '@mantine/core'
import { useState } from 'react'
import type { AccountView, Currency } from '@/shared/api/types'
import { ACCOUNT_TYPES, CURRENCIES } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { useOpenAccount, type OpenAccount } from '../api'

export function OpenAccountForm({
  holderId,
  onDone,
}: {
  holderId: string
  onDone: (account: AccountView) => void
}) {
  const open = useOpenAccount()
  const [type, setType] = useState<OpenAccount['type']>('SAVINGS')
  const [currency, setCurrency] = useState<Currency>('HNL')

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault()
        open.mutate({ holderId, type, currency }, { onSuccess: onDone })
      }}
    >
      <Stack>
        <Stack gap={4}>
          <Text size="sm" fw={500}>
            Type
          </Text>
          <SegmentedControl
            value={type}
            onChange={setType}
            data={ACCOUNT_TYPES.map((value) => ({ value, label: humanize(value) }))}
          />
        </Stack>
        <Stack gap={4}>
          <Text size="sm" fw={500}>
            Currency
          </Text>
          <SegmentedControl
            value={currency}
            onChange={setCurrency}
            data={CURRENCIES.map((value) => ({ value, label: value }))}
          />
        </Stack>
        <Text size="sm" c="dimmed">
          The account number is assigned by TPS. A new account starts active, with no money.
        </Text>
        {open.isError && <ErrorAlert error={open.error} title="Not opened" />}
        <Button type="submit" loading={open.isPending}>
          Open account
        </Button>
      </Stack>
    </form>
  )
}
