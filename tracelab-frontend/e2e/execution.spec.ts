import { test, expect } from '@playwright/test'

test('executes Java, shows output, and exposes trace replay', async ({ page }) => {
  const email = `execution-${Date.now()}-${Math.random().toString(36).slice(2)}@example.com`

  await page.goto('/')
  await page.getByRole('button', { name: 'Create account' }).first().click()
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill('PlaywrightPass123!')
  await page.getByRole('button', { name: 'Create account' }).click()

  await page.getByRole('button', { name: 'Run' }).click()
  await expect(page.getByText('Success', { exact: true })).toBeVisible({ timeout: 60_000 })
  await expect(page.locator('.console-output').getByText(/Done!/)).toBeVisible({ timeout: 60_000 })
  await expect(page.locator('.history-row').first()).toContainText(/TL-\d+/)

  await page.reload()
  const historyRow = page.locator('.history-row').first()
  await expect(historyRow).toContainText(/TL-\d+/)
  await historyRow.click()

  await expect(page.getByText('Success', { exact: true })).toBeVisible({ timeout: 60_000 })
  await expect(page.locator('.console-output').getByText(/Done!/)).toBeVisible()
  const timeline = page.getByRole('slider', { name: 'Execution timeline' })
  await expect(timeline).toBeEnabled()
  const initialStep = await timeline.inputValue()
  await page.getByRole('button', { name: 'Next step' }).click()
  await expect(timeline).not.toHaveValue(initialStep)
})
