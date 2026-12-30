import { test, expect } from '@playwright/test'

test('registers a real user and enters the workspace', async ({ page }) => {
  const email = `e2e-${Date.now()}-${Math.random().toString(36).slice(2)}@example.com`

  await page.goto('/')
  await page.getByRole('button', { name: 'Create account' }).first().click()
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill('PlaywrightPass123!')
  await page.getByRole('button', { name: 'Create account' }).click()

  await expect(page.getByText('Java project')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Run' })).toBeEnabled()
})
