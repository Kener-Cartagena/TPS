import { zodResolver } from '@hookform/resolvers/zod'
import { Button, Stack, TextInput } from '@mantine/core'
import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { z } from 'zod'
import { AccountSelect } from '@/features/accounts'
import type { Currency } from '@/shared/api/types'
import { useIdempotencyKey } from '@/shared/api/idempotency'
import { applyFieldErrors } from '@/shared/ui/forms'
import { useMoneyOperation } from '../api'
import { OperationOutcome } from './OperationOutcome'
import { amount, description, optional } from './schema'

const schema = z.object({
  accountId: z.string().min(1, 'Choose an account'),
  amount,
  description,
})

type Values = z.infer<typeof schema>

/** A deposit or a withdrawal of cash: money comes in from, or goes out to, the counter. */
export function CashOperationForm({ kind }: { kind: 'DEPOSIT' | 'WITHDRAWAL' }) {
  const operation = useMoneyOperation()
  const idempotency = useIdempotencyKey()
  const [currency, setCurrency] = useState<Currency>()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { accountId: '', amount: '', description: '' },
  })

  const submit = form.handleSubmit(async (values) => {
    if (!currency) {
      return
    }
    try {
      await operation.mutateAsync({
        key: idempotency.key,
        operation: {
          kind,
          body: {
            accountId: values.accountId,
            amount: values.amount,
            currency,
            description: optional(values.description),
          },
        },
      })
      idempotency.settle()
      form.reset({ accountId: values.accountId, amount: '', description: '' })
    } catch (error) {
      idempotency.settle(error)
      applyFieldErrors(error, form.setError, ['amount', 'description'])
    }
  })

  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={480}>
        <Controller
          control={form.control}
          name="accountId"
          render={({ field, fieldState }) => (
            <AccountSelect
              label="Account"
              required
              value={field.value || null}
              onChange={(account) => {
                field.onChange(account?.id ?? '')
                setCurrency(account?.currency)
              }}
              error={fieldState.error?.message}
            />
          )}
        />
        <TextInput
          label="Amount"
          placeholder="0.00"
          inputMode="decimal"
          withAsterisk
          rightSection={currency}
          rightSectionWidth={48}
          {...form.register('amount')}
          error={form.formState.errors.amount?.message}
        />
        <TextInput
          label="Description"
          placeholder={kind === 'DEPOSIT' ? 'Cash deposit at branch' : 'Cash withdrawal at branch'}
          {...form.register('description')}
          error={form.formState.errors.description?.message}
        />
        <OperationOutcome result={operation.data} error={operation.error} />
        <Button
          type="submit"
          loading={operation.isPending}
          color={kind === 'DEPOSIT' ? 'teal' : 'orange'}
        >
          {kind === 'DEPOSIT' ? 'Deposit' : 'Withdraw'}
        </Button>
      </Stack>
    </form>
  )
}
