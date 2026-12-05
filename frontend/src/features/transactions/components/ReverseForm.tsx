import { zodResolver } from '@hookform/resolvers/zod'
import { Button, Stack, Text, Textarea } from '@mantine/core'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import type { TransactionView } from '@/shared/api/types'
import { useIdempotencyKey } from '@/shared/api/idempotency'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { Money } from '@/shared/ui/Money'
import { useReverse } from '../api'

const schema = z.object({
  reason: z.string().trim().min(1, 'Say why it is reversed').max(200, 'At most 200 characters'),
})

type Values = z.infer<typeof schema>

export function ReverseForm({
  transaction,
  onDone,
}: {
  transaction: TransactionView
  onDone: (reversal: TransactionView) => void
}) {
  const reverse = useReverse(transaction.id ?? '')
  const idempotency = useIdempotencyKey()
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { reason: '' } })

  const submit = form.handleSubmit(async ({ reason }) => {
    try {
      const { transaction: reversal } = await reverse.mutateAsync({
        reason,
        key: idempotency.key,
      })
      idempotency.settle()
      onDone(reversal)
    } catch (error) {
      idempotency.settle(error)
    }
  })

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        <Text size="sm">
          A new transaction moves{' '}
          <Money amount={transaction.amount} currency={transaction.currency} /> back. The original
          stays in the history, marked as reversed.
        </Text>
        <Textarea
          label="Reason"
          placeholder="Deposit registered twice by mistake"
          withAsterisk
          autosize
          minRows={2}
          {...form.register('reason')}
          error={form.formState.errors.reason?.message}
        />
        {reverse.isError && <ErrorAlert error={reverse.error} title="Not reversed" />}
        <Button type="submit" color="violet" loading={reverse.isPending}>
          Reverse transaction
        </Button>
      </Stack>
    </form>
  )
}
