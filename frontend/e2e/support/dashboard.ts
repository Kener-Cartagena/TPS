import { expect, type Locator, type Page } from '@playwright/test'
import { type Credentials, SCREENSHOTS } from './env.ts'

/** Signs in through the login page and waits for the home page. */
export async function signIn(page: Page, user: Credentials) {
  await page.goto('/login')
  await field(page, 'Username').fill(user.username)
  await page.getByLabel(/^Password/).fill(user.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { name: `Hello, ${user.username}` })).toBeVisible()
}

export async function goTo(page: Page, section: string) {
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: section }).click()
}

/**
 * A visible text field, by its whole label (a required one ends in an asterisk). Hidden
 * tab panels stay on the page, so fields are found by role, which skips them.
 */
export function field(scope: Page | Locator, label: string) {
  return scope.getByRole('textbox', { name: wholeLabel(label) })
}

/** A label as a whole, with or without the asterisk of a required field. */
function wholeLabel(label: string): RegExp {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  return new RegExp(`^${escaped}( \\*)?$`)
}

/** Picks an account in an account field by typing its number, as a person would. */
export async function chooseAccount(page: Page, label: string, accountNumber: string) {
  const input = page.getByRole('combobox', { name: wholeLabel(label) })
  await input.click()
  await input.fill(accountNumber)
  await page.getByRole('option', { name: new RegExp(accountNumber) }).click()
}

/** With SCREENSHOTS set, saves the page for the README (docs/images). */
export async function screenshot(page: Page, name: string) {
  if (SCREENSHOTS) {
    await page.screenshot({ path: `../docs/images/dashboard-${name}.png` })
  }
}

/** A value unique to this run, so the flows can run again and again on one database. */
export function runId() {
  return `${Date.now()}`.slice(-9)
}
