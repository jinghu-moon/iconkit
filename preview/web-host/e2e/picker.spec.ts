import { expect, test } from '@playwright/test'
import { writeFileSync } from 'node:fs'

test('loads complete pack indexes and requests thumbnails only for visible results', async ({ page }) => {
  const indexes = new Set<string>()
  const thumbs = new Set<string>()
  page.on('request', (request) => {
    const url = request.url()
    if (url.endsWith('/index.json')) indexes.add(url)
    if (url.endsWith('.png')) thumbs.add(url)
  })
  await page.goto('/')
  await expect(page.getByText('6,898 icons')).toBeVisible()
  expect(indexes.size).toBe(2)
  const version = process.env.ICONKIT_PICKER_VERSION ?? '0.1.0-SNAPSHOT'
  expect([...indexes].every((url) => new URL(url).pathname.split('/').includes(version))).toBe(true)
  expect(thumbs.size).toBeLessThanOrEqual(32)
  expect([...thumbs].some((url) => url.includes('_Send.png'))).toBe(false)
  const send = page.getByLabel('Search icons')
  await send.fill('send')
  const outline = page.getByRole('button', { name: 'Send · tabler-outline · outline', exact: true })
  const filled = page.getByRole('button', { name: 'Send · tabler-filled · filled', exact: true })
  await outline.click()
  await filled.click()
  await expect.poll(() => [...thumbs].some((url) => url.includes('outline_Send.png'))).toBe(true)
  await page.getByRole('button', { name: 'Copy Kotlin' }).click()
  await expect(page.getByText('Kotlin copied.')).toBeVisible()
  const code = await page.evaluate(() => navigator.clipboard.readText())
  expect(code).toContain('KitIcons.Tabler.Outline.TablerOutlineSend')
  expect(code).toContain('KitIcons.Tabler.Filled.TablerFilledSend')
  const [imports, references] = code.replace(/\r\n/g, '\n').split('\n\n')
  writeFileSync(process.env.ICONKIT_PICKER_SNIPPET!, [
    'package com.iconkit.consumer',
    imports,
    ...references!.split('\n').map((reference, index) => 'internal val copiedIcon' + index + ' get() = ' + reference),
  ].join('\n\n'))
  await page.getByLabel('Pack', { exact: true }).selectOption('iconkit-tabler-filled')
  await expect(outline).toHaveCount(0)
  await expect(filled).toBeVisible()
  await send.fill('zzzzzz')
  await expect(page.getByText('No matching icons.')).toBeVisible()
})
