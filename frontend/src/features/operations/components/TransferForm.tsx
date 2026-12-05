import { zodResolver } from '@hookform/resolvers/zod'
import { Button, Stack, Text, TextInput } from '@mantine/core'
import { useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { z } from 'zod'
import { AccountSelect } from '@/features/accounts'
import type { Currency } from '@/shared/api/types'
import { useIdempotencyKey } from '@/shared/api/idempotency'
import { applyFieldErrors } from '@/shared/ui/forms'
import { useMoneyOperation } from '../api'
import { OperationOutcome } from './OperationOutcome'
import { amount, description, optional } from './schema'

const schema = z.object({
  sourceAccountId: z.string().min(1, 'Choose the account to take the money from'),
  destinationAccountId: z.string().min(1, 'Choose the account to send the money to'),
  amount,
  description,
})

type Values = z.infer<typeof schema>

/** Moves money between two accounts of TPS, of the same currency. */
export function TransferForm() {
  const operation = useMoneyOperation()
  const idempotency = useIdempotencyKey()
  const [currency, setCurrency] = useState<Currency>()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      sourceAccountId: '',
      destinationAccountId: '',
      amount: '',
      description: '',
    },
  })
  const sourceAccountId = useWatch({ control: form.control, name: 'sourceAccountId' })

  const submit = form.handleSubmit(async (values) => {
    if (!currency) {
      return
    }
    try {
      await operation.mutateAsync({
        key: idempotency.key,
        operation: {
          kind: 'TRANSFER',
          body: {
            sourceAccountId: values.sourceAccountId,
            destinationAccountId: values.destinationAccountId,
            amount: values.amount,
            currency,
            description: optional(values.description),
          },
        },
      })
      idempotency.settle()
      form.reset({ ...values, amount: '', description: '' })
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
          name="sourceAccountId"
          render={({ field, fieldState }) => (
            <AccountSelect
              label="From"
              required
              value={field.value || null}
              onChange={(account) => {
                field.onChange(account?.id ?? '')
                setCurrency(account?.currency)
                // The destination must be another account of the same currency.
                form.setValue('destinationAccountId', '')
              }}
              error={fieldState.error?.message}
            />
          )}
        />
        <Controller
          control={form.control}
          name="destinationAccountId"
          render={({ field, fieldState }) => (
            <AccountSelect
              label="To"
              required
              placeholder={sourceAccountId ? 'Search by account number' : 'Choose the source first'}
              currency={currency}
              exclude={sourceAccountId}
              value={field.value || null}
              onChange={(account) => field.onChange(account?.id ?? '')}
              error={fieldState.error?.message}
            />
          )}
        />
        {currency && (
          <Text size="xs" c="dimmed">
            Only {currency} accounts can receive this transfer.
          </Text>
        )}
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
          placeholder="Rent for December"
          {...form.register('description')}
          error={form.formState.errors.description?.message}
        />
        <OperationOutcome result={operation.data} error={operation.error} />
        <Button type="submit" loading={operation.isPending}>
          Transfer
        </Button>
      </Stack>
    </form>
  )
}
