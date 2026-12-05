import { expect, type Page, test } from '@playwright/test'
import { chooseAccount, field, goTo, runId, screenshot, signIn } from './support/dashboard.ts'
import { OPERATOR } from './support/env.ts'

/** Opens an HNL savings account for the holder on screen and returns its number. */
async function openAccount(page: Page): Promise<string> {
  await page.getByRole('button', { name: 'Open account' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Open account' }).click()
  const heading = page.getByRole('heading', { name: /^Account \d{12}/ })
  await expect(heading).toBeVisible()
  const accountNumber = (await heading.textContent())?.match(/\d{12}/)?.[0]
  expect(accountNumber).toBeDefined()
  return accountNumber ?? ''
}

test('an operator opens accounts, moves money and pays a bill', async ({ page }) => {
  const run = runId()
  const holder = `E2E Customer ${run}`

  await signIn(page, OPERATOR)

  // A new customer, with two accounts.
  await goTo(page, 'Holders')
  await page.getByRole('button', { name: 'Register holder' }).click()
  const dialog = page.getByRole('dialog')
  await field(dialog, 'Full name').fill(holder)
  await field(dialog, 'Document number').fill(`0801${run}`)
  await dialog.getByRole('button', { name: 'Register holder' }).click()
  await expect(page.getByRole('heading', { name: holder })).toBeVisible()

  const first = await openAccount(page)
  await page.goBack()
  await expect(page.getByRole('heading', { name: holder })).toBeVisible()
  const second = await openAccount(page)

  // A deposit into the first account.
  await goTo(page, 'Operations')
  await page.getByRole('tab', { name: 'Deposit' }).click()
  const deposit = page.getByRole('tabpanel')
  await chooseAccount(page, 'Account', first)
  await field(deposit, 'Amount').fill('1000.00')
  await deposit.getByRole('button', { name: 'Deposit' }).click()
  await expect(deposit.getByText('Done')).toBeVisible()

  // A transfer to the second one, followed to its transaction.
  await page.getByRole('tab', { name: 'Transfer' }).click()
  const transfer = page.getByRole('tabpanel')
  await chooseAccount(page, 'From', first)
  await chooseAccount(page, 'To', second)
  await field(transfer, 'Amount').fill('250.00')
  await field(transfer, 'Description').fill('Rent for December')
  await screenshot(page, 'operations')
  await transfer.getByRole('button', { name: 'Transfer', exact: true }).click()
  await expect(transfer.getByText('Done')).toBeVisible()
  await transfer.getByRole('link', { name: 'See the transaction' }).click()
  await expect(page.getByRole('heading', { name: /Transfer/ })).toContainText('Completed')
  await expect(page.getByText('Rent for December')).toBeVisible()
  await screenshot(page, 'transaction')

  // A payment the simulated provider answers later (beneficiary ending in 9002): the page
  // follows it until the provider approves it.
  await goTo(page, 'Payments')
  await page.getByRole('link', { name: 'New payment' }).click()
  await chooseAccount(page, 'Pay from', first)
  await field(page, 'Beneficiary').fill('Water Company')
  await field(page, "Beneficiary's account number").fill('HN00BANK00009002')
  await field(page, 'Amount').fill('100.00')
  await page.getByRole('button', { name: 'Pay' }).click()
  const payment = page.getByRole('heading', { name: /Payment to Water Company/ })
  await expect(payment).toBeVisible()
  await expect(payment).toContainText('Completed', { timeout: 60_000 })
  await screenshot(page, 'payment')

  // The ledger agrees: 1000.00 in, 250.00 out, 100.00 paid.
  await page.locator('a[href^="/accounts/"]').first().click()
  await expect(page.getByRole('heading', { name: `Account ${first}` })).toBeVisible()
  await expect(page.getByText('HNL 650.00').first()).toBeVisible()
  await screenshot(page, 'account')
})
