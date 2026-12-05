import { expect, test } from '@playwright/test'
import { goTo, signIn } from './support/dashboard.ts'
import { AUDITOR, OPERATOR } from './support/env.ts'

test('an auditor reads everything and changes nothing', async ({ page }) => {
  await signIn(page, AUDITOR)
  const navigation = page.getByRole('navigation', { name: 'Main' })
  await expect(navigation.getByRole('link', { name: 'Transactions' })).toBeVisible()
  await expect(navigation.getByRole('link', { name: 'Operations' })).toHaveCount(0)

  await goTo(page, 'Transactions')
  await expect(page.getByRole('heading', { name: 'Transactions' })).toBeVisible()

  await page.goto('/operations')
  await expect(page.getByText('Not available for your role')).toBeVisible()
})

test('a session survives a reload, and ends when the user signs out', async ({ page }) => {
  await signIn(page, OPERATOR)
  await goTo(page, 'Accounts')
  await expect(page.getByRole('heading', { name: 'Accounts' })).toBeVisible()

  await page.reload()
  await expect(page.getByRole('heading', { name: 'Accounts' })).toBeVisible()

  await page.getByRole('button', { name: /sign out/i }).click()
  await expect(page).toHaveURL(/\/login/)
  await page.goto('/accounts')
  await expect(page).toHaveURL(/\/login/)
})
