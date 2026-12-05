import { zodResolver } from '@hookform/resolvers/zod'
import { Anchor, Button, Stack, Text, TextInput } from '@mantine/core'
import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { z } from 'zod'
import { AccountSelect } from '@/features/accounts'
import type { Currency, PaymentView } from '@/shared/api/types'
import { useIdempotencyKey } from '@/shared/api/idempotency'
import { ApiError } from '@/shared/api/problem'
import { AMOUNT_PATTERN } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { applyFieldErrors } from '@/shared/ui/forms'
import { useCreatePayment } from '../api'

const schema = z.object({
  sourceAccountId: z.string().min(1, 'Choose the account that pays'),
  beneficiaryName: z.string().trim().min(1, 'Required').max(100, 'At most 100 characters'),
  beneficiaryAccount: z
    .string()
    .trim()
    .toUpperCase()
    .regex(/^[A-Z0-9]{4,34}$/, '4 to 34 letters or digits, e.g. HN00BANK00001234'),
  amount: z.string().trim().regex(AMOUNT_PATTERN, 'A positive amount with at most 2 decimals'),
  description: z.string().trim().max(200, 'At most 200 characters'),
})

type Values = z.infer<typeof schema>

export function PaymentForm({ onDone }: { onDone: (payment: PaymentView) => void }) {
  const create = useCreatePayment()
  const idempotency = useIdempotencyKey()
  const [currency, setCurrency] = useState<Currency>()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      sourceAccountId: '',
      beneficiaryName: '',
      beneficiaryAccount: '',
      amount: '',
      description: '',
    },
  })

  const submit = form.handleSubmit(async (values) => {
    if (!currency) {
      return
    }
    try {
      const { payment } = await create.mutateAsync({
        key: idempotency.key,
        payment: {
          sourceAccountId: values.sourceAccountId,
          amount: values.amount,
          currency,
          description: values.description || undefined,
          beneficiary: {
            name: values.beneficiaryName,
            accountNumber: values.beneficiaryAccount,
          },
        },
      })
      idempotency.settle()
      onDone(payment)
    } catch (error) {
      idempotency.settle(error)
      applyFieldErrors(error, form.setError, ['amount', 'description', 'sourceAccountId'])
    }
  })

  const failedPayment = create.error instanceof ApiError ? create.error.transactionId : undefined
  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={480}>
        <Controller
          control={form.control}
          name="sourceAccountId"
          render={({ field, fieldState }) => (
            <AccountSelect
              label="Pay from"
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
          label="Beneficiary"
          placeholder="Water Company"
          withAsterisk
          {...form.register('beneficiaryName')}
          error={form.formState.errors.beneficiaryName?.message}
        />
        <TextInput
          label="Beneficiary's account number"
          placeholder="HN00BANK00001234"
          withAsterisk
          {...form.register('beneficiaryAccount')}
          error={form.formState.errors.beneficiaryAccount?.message}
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
          placeholder="Water bill, November"
          {...form.register('description')}
          error={form.formState.errors.description?.message}
        />
        {create.isError && <ErrorAlert error={create.error} title="Not paid" />}
        {failedPayment && (
          <Text size="sm">
            The outcome was recorded.{' '}
            <Anchor component={Link} to={`/payments/${failedPayment}`} size="sm">
              See the payment
            </Anchor>
          </Text>
        )}
        <Button type="submit" loading={create.isPending}>
          Pay
        </Button>
      </Stack>
    </form>
  )
}
