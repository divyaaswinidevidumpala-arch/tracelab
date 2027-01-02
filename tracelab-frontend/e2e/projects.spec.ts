import { test, expect } from '@playwright/test'

test('creates, persists, and deletes a project through the real UI', async ({ page }) => {
  const email = `project-${Date.now()}-${Math.random().toString(36).slice(2)}@example.com`
  const projectName = `E2E Project ${Date.now()}`

  await page.goto('/')
  await page.getByRole('button', { name: 'Create account' }).first().click()
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill('PlaywrightPass123!')
  await page.getByRole('button', { name: 'Create account' }).click()

  await page.getByRole('button', { name: /Java project/i }).click()
  await page.getByPlaceholder('Project name').fill(projectName)
  await page.getByPlaceholder('Optional description').fill('Created by Playwright verification')
  await page.getByRole('button', { name: 'Create project' }).click()

  await expect(page.getByText(projectName, { exact: true }).last()).toBeVisible()
  await page.reload()
  await page.getByRole('button', { name: new RegExp(projectName, 'i') }).click()
  await page.getByRole('button', { name: `Delete ${projectName}` }).click()
  await expect(page.getByRole('button', { name: new RegExp(`${projectName} Created`, 'i') })).not.toBeVisible()
})
