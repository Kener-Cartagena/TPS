import { Text, type TextProps } from '@mantine/core'
import type { Currency } from '@/shared/api/types'
import { formatMoney } from '@/shared/format/format'

export function Money({
  amount,
  currency,
  ...props
}: { amount: string | undefined; currency: Currency | undefined } & TextProps) {
  return (
    <Text component="span" ff="monospace" inherit {...props}>
      {formatMoney(amount, currency)}
    </Text>
  )
}
