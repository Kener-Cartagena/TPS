import { screen } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'

/** A field's label, with or without the asterisk of a required field. */
export function label(text: string): RegExp {
  return new RegExp(`^${text}( \\*)?$`)
}

/** Picks an option of a Mantine Select, found by its label, the way a person does. */
export async function choose(user: UserEvent, field: string, option: string | RegExp) {
  await user.click(screen.getByRole('combobox', { name: label(field) }))
  await user.click(await screen.findByRole('option', { name: option }))
}
