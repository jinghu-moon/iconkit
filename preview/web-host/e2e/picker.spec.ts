import { expect, test } from '@playwright/test'
import { writeFileSync } from 'node:fs'

test.use({ locale: 'en-US' })

test('loads complete pack indexes and requests thumbnails only for visible results', async ({ page }) => {
  const indexes = new Set<string>()
  const thumbs = new Set<string>()
  page.on('request', (request) => {
    const url = request.url()
    if (url.endsWith('/index.json')) indexes.add(url)
    if (url.endsWith('.png')) thumbs.add(url)
  })
  await page.goto('/')
  await expect(page.getByText('5,525 icons')).toBeVisible()
  const pack = page.getByRole('combobox', { name: 'Pack' })
  await expect(pack).toHaveAccessibleDescription('Tabler Outline')
  expect(indexes.size).toBe(2)
  const version = process.env.ICONKIT_PICKER_VERSION ?? '0.1.0-SNAPSHOT'
  expect([...indexes].every((url) => new URL(url).pathname.split('/').includes(version))).toBe(true)
  expect(thumbs.size).toBeLessThanOrEqual(32)
  expect([...thumbs].some((url) => url.includes('_Send.png'))).toBe(false)
  const send = page.getByLabel('Search icons')
  await send.fill('send')
  const outline = page.getByRole('button', { name: 'Send · Tabler Outline · Outline', exact: true })
  const filled = page.getByRole('button', { name: 'Send · Tabler Filled · Filled', exact: true })
  await outline.click()
  await expect(filled).toHaveCount(0)
  await pack.click()
  await page.getByRole('option', { name: 'All packs', exact: true }).click()
  const tabler = page.getByRole('group', { name: 'Tabler', exact: true })
  await expect(tabler.getByRole('heading', { name: 'Tabler' })).toBeVisible()
  await expect(tabler.getByRole('button', { name: 'Send · Tabler Outline · Outline', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await expect(tabler.getByRole('button', { name: 'Send · Tabler Filled · Filled', exact: true })).toBeVisible()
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
  await pack.click()
  await page.getByRole('option', { name: 'Tabler Filled', exact: true }).click()
  await expect(tabler).toHaveCount(0)
  await expect(outline).toHaveCount(0)
  await expect(filled).toBeVisible()
  await send.fill('zzzzzz')
  await expect(page.getByText('No matching icons.')).toBeVisible()
})

test('pack and style filters support keyboard selection and dismissal', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('button', { name: 'Next' })).toBeVisible()

  const pack = page.getByRole('combobox', { name: 'Pack' })
  const style = page.getByRole('combobox', { name: 'Style' })
  const options = page.getByRole('listbox', { name: 'Pack' })
  await pack.focus()
  await pack.press('ArrowDown')
  await expect(options).toBeVisible()
  const filled = options.getByRole('option', { name: 'Tabler Filled', exact: true })
  const outline = options.getByRole('option', { name: 'Tabler Outline', exact: true })
  const outlineId = await outline.getAttribute('id')
  expect(outlineId).toBeTruthy()
  await pack.press('t')
  await expect(pack).toHaveAttribute('aria-activedescendant', (await filled.getAttribute('id'))!)
  await pack.press('Enter')
  await expect(pack).toHaveAccessibleDescription('Tabler Filled')
  await expect(options).toBeHidden()

  await pack.press('ArrowDown')
  await pack.press('ArrowDown')
  await expect(pack).toHaveAttribute('aria-activedescendant', outlineId!)
  await pack.press('Escape')
  await expect(pack).toHaveAccessibleDescription('Tabler Filled')
  await expect(pack).toBeFocused()
  await expect(options).toBeHidden()

  await style.click()
  await page.getByRole('option', { name: 'Outline', exact: true }).click()
  await expect(page.getByText('No matching icons.')).toBeVisible()
  await style.click()
  await page.getByLabel('Search icons').click()
  await expect(page.getByRole('listbox', { name: 'Style' })).toBeHidden()
  await expect(style).toHaveAccessibleDescription('Outline')
})

test('loads render evidence on demand and compares the matching pair', async ({ page }) => {
  const requests: string[] = []
  page.on('request', (request) => {
    if (request.url().includes('/comparison/')) requests.push(new URL(request.url()).pathname)
  })
  await page.goto('/')
  await page.getByLabel('Search icons').fill('send')
  const outline = page.getByRole('button', { name: 'Send · Tabler Outline · Outline', exact: true })
  await outline.click()
  expect(requests).toEqual([])

  const images = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    canvas.width = 3
    canvas.height = 1
    const context = canvas.getContext('2d')!
    context.fillStyle = 'rgb(0 0 0)'
    context.fillRect(0, 0, 3, 1)
    const reference = canvas.toDataURL().split(',')[1]!
    context.fillStyle = 'rgb(12 0 0)'
    context.fillRect(1, 0, 1, 1)
    context.fillStyle = 'rgb(13 0 0)'
    context.fillRect(2, 0, 1, 1)
    return { reference, compose: canvas.toDataURL().split(',')[1]! }
  })
  await page.route('**/comparison/outline_Send/result.json', (route) => route.fulfill({ json: {
    width: 3, height: 1, diffRatio: 1 / 3, differentPixels: 1, status: 'fail',
    scale: 8, samplesPerAxis: 8, environment: 'Paparazzi',
  } }))
  for (const [name, base64] of Object.entries(images)) {
    await page.route('**/comparison/outline_Send/' + name + '.png', (route) =>
      route.fulfill({ contentType: 'image/png', body: Buffer.from(base64, 'base64') }))
  }

  const compare = page.getByRole('button', { name: 'Compare renders · Send · Tabler Outline · Outline' })
  await compare.click()
  const dialog = page.getByRole('dialog', { name: 'Send' })
  await expect(dialog.getByText('1 / 3 pixels', { exact: false })).toBeVisible()
  await expect(dialog.getByRole('img', { name: 'Source SVG render' })).toBeVisible()
  await expect(dialog.getByRole('img', { name: 'Generated Android Compose render' })).toBeVisible()
  await dialog.getByRole('button', { name: 'Onion skin' }).click()
  await dialog.getByRole('slider', { name: 'Compose opacity' }).fill('75')
  await expect(dialog.getByRole('img', { name: 'Android Compose overlay' })).toHaveCSS('opacity', '0.75')
  await dialog.getByRole('button', { name: 'Heatmap' }).click()
  const heatmap = dialog.getByRole('img', { name: 'Pixel difference heatmap' })
  await expect.poll(
    () => heatmap.evaluate((canvas) => Array.from(
      (canvas as HTMLCanvasElement).getContext('2d')!.getImageData(0, 0, 3, 1).data,
    )),
  ).toEqual([18, 18, 18, 255, 65, 182, 235, 255, 255, 184, 40, 255])
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(compare).toBeFocused()

  await page.unroute('**/comparison/outline_Send/result.json')
  await page.route('**/comparison/outline_Send/result.json', (route) =>
    route.fulfill({ status: 404, json: { error: 'No matching pixel report was found for this icon.' } }))
  await compare.click()
  await expect(dialog.getByRole('alert')).toHaveText('No matching pixel report was found for this icon.')
  await expect(dialog.getByRole('img')).toHaveCount(0)
  expect(requests.every((path) => path.includes('/comparison/outline_Send/'))).toBe(true)
})

test('switches language without dropping the selection and remembers it after reload', async ({ page }) => {
  await page.goto('/')
  await page.getByLabel('Search icons').fill('send')
  const card = page.getByRole('button', { name: 'Send · Tabler Outline · Outline', exact: true })
  await card.click()
  const bounds = await card.boundingBox()
  expect(Math.abs(bounds!.width - bounds!.height)).toBeLessThan(1)
  await page.getByRole('button', { name: '简体中文' }).click()
  await expect(page.locator('html')).toHaveAttribute('lang', 'zh-CN')
  await expect(page).toHaveTitle('IconKit 图标选择器')
  await expect(page.getByRole('heading', { name: '图标浏览器' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Send · Tabler 线框 · 线框', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await page.route('**/comparison/outline_Send/result.json', (route) =>
    route.fulfill({ status: 404, json: { error: 'No matching pixel report was found for this icon.' } }))
  await page.getByRole('button', { name: '对比渲染 · Send · Tabler 线框 · 线框' }).click()
  await expect(page.getByRole('alert')).toHaveText('没有找到这枚图标对应的像素报告。')
  await page.reload()
  await expect(page.getByRole('combobox', { name: '图标包' })).toHaveAccessibleDescription('Tabler 线框')
  await page.getByRole('button', { name: 'English' }).click()
  await expect(page.getByLabel('Search icons')).toBeVisible()
})
