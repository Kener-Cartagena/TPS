import { zodResolver } from '@hookform/resolvers/zod'
import { Button, Select, Stack, Textarea } from '@mantine/core'
import { Controller, useForm } from 'react-hook-form'
import { z } from 'zod'
import type { AccountView } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { useChangeAccountStatus } from '../api'
import { NEXT_STATUSES } from '../status'

const schema = z.object({
  status: z.enum(['ACTIVE', 'SUSPENDED', 'CLOSED'], { message: 'Choose a status' }),
  reason: z.string().trim().min(3, 'At least 3 characters').max(255, 'At most 255 characters'),
})

type Values = z.infer<typeof schema>

export function ChangeStatusForm({
  account,
  onDone,
}: {
  account: AccountView
  onDone: (account: AccountView) => void
}) {
  const change = useChangeAccountStatus(account.id ?? '')
  const options = account.status ? NEXT_STATUSES[account.status] : []
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { status: options[0], reason: '' },
  })

  const submit = form.handleSubmit(async (values) => {
    try {
      onDone(await change.mutateAsync(values))
    } catch {
      // Shown below.
    }
  })

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        <Controller
          control={form.control}
          name="status"
          render={({ field }) => (
            <Select
              label="New status"
              data={options.map((value) => ({ value, label: humanize(value) }))}
              value={field.value ?? null}
              onChange={(value) => field.onChange(value ?? undefined)}
              error={form.formState.errors.status?.message}
              allowDeselect={false}
            />
          )}
        />
        <Textarea
          label="Reason"
          withAsterisk
          autosize
          minRows={2}
          {...form.register('reason')}
          error={form.formState.errors.reason?.message}
        />
        {change.isError && <ErrorAlert error={change.error} title="Status not changed" />}
        <Button type="submit" loading={form.formState.isSubmitting}>
          Change status
        </Button>
      </Stack>
    </form>
  )
}
