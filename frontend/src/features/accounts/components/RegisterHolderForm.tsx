import { zodResolver } from '@hookform/resolvers/zod'
import { Button, Select, Stack, TextInput } from '@mantine/core'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { z } from 'zod'
import type { AccountHolderView } from '@/shared/api/types'
import { DOCUMENT_TYPES, HOLDER_TYPES } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { applyFieldErrors } from '@/shared/ui/forms'
import { useRegisterHolder } from '../api'

const DOCUMENT_HINTS = {
  DNI: '13 digits, dashes allowed: 0801-1990-12345',
  RTN: '14 digits, dashes allowed',
  PASSPORT: '6 to 20 letters or digits',
} as const

const schema = z.object({
  fullName: z.string().trim().min(1, 'Required').max(150, 'At most 150 characters'),
  holderType: z.enum(['PERSON', 'BUSINESS']),
  documentType: z.enum(['DNI', 'RTN', 'PASSPORT']),
  documentNumber: z.string().trim().min(1, 'Required').max(25, 'At most 25 characters'),
})

type Values = z.infer<typeof schema>

export function RegisterHolderForm({ onDone }: { onDone: (holder: AccountHolderView) => void }) {
  const register = useRegisterHolder()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      fullName: '',
      holderType: 'PERSON',
      documentType: 'DNI',
      documentNumber: '',
    },
  })
  const documentType = useWatch({ control: form.control, name: 'documentType' })

  const submit = form.handleSubmit(async (values) => {
    try {
      onDone(await register.mutateAsync(values))
    } catch (error) {
      applyFieldErrors(error, form.setError, ['fullName', 'documentNumber'])
    }
  })

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        <TextInput
          label="Full name"
          withAsterisk
          {...form.register('fullName')}
          error={form.formState.errors.fullName?.message}
        />
        <Controller
          control={form.control}
          name="holderType"
          render={({ field }) => (
            <Select
              label="Type"
              data={HOLDER_TYPES.map((value) => ({ value, label: humanize(value) }))}
              value={field.value}
              onChange={(value) => value && field.onChange(value)}
              allowDeselect={false}
            />
          )}
        />
        <Controller
          control={form.control}
          name="documentType"
          render={({ field }) => (
            <Select
              label="Document"
              data={DOCUMENT_TYPES.map((value) => ({ value, label: value }))}
              value={field.value}
              onChange={(value) => value && field.onChange(value)}
              allowDeselect={false}
            />
          )}
        />
        <TextInput
          label="Document number"
          description={DOCUMENT_HINTS[documentType]}
          withAsterisk
          {...form.register('documentNumber')}
          error={form.formState.errors.documentNumber?.message}
        />
        {register.isError && <ErrorAlert error={register.error} title="Not registered" />}
        <Button type="submit" loading={form.formState.isSubmitting}>
          Register holder
        </Button>
      </Stack>
    </form>
  )
}
