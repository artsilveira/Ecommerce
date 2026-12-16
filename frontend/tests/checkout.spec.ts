import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const user = { id: 42, name: 'Cliente do Checkout', email: 'checkout@exemplo.test', role: 'CUSTOMER' }
const session = { user, csrfToken: 'csrf-checkout' }
const line = {
  variantId: 11,
  productName: 'Moldura Essencial',
  sku: 'WHITE-20X30',
  material: 'Madeira',
  finish: 'Branca',
  widthCm: 20,
  heightCm: 30,
  measurementReference: 'INTERNAL',
  quantity: 2,
  unitPrice: 69.9,
  lineTotal: 139.8,
}
const review = {
  items: [line],
  fulfillmentMethod: 'PICKUP',
  recipientName: user.name,
  deliveryAddress: null,
  deliveryZone: null,
  subtotal: 139.8,
  shippingFee: 0,
  total: 139.8,
  reviewHash: 'a'.repeat(64),
}
const order = {
  ...review,
  id: 9,
  status: 'PENDING_PAYMENT',
  createdAt: new Date().toISOString(),
  reservationExpiresAt: new Date(Date.now() + 1800000).toISOString(),
}
async function setup(page: Page, authenticated = true) {
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'SIMULATED' } }))
  await page.addInitScript(() => {
    if (!localStorage.getItem('casa.cart.v1'))
      localStorage.setItem(
        'casa.cart.v1',
        JSON.stringify({ version: 1, items: [{ productId: 1, variantId: 11, quantity: 2 }] }),
      )
  })
  await page.route('**/api/orders/*/payments', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/checkout/options', (route) =>
    route.fulfill({ json: { pickupFee: 0, centralFee: 15, neighborhoodsFee: 25 } }),
  )
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ status: authenticated ? 200 : 401, json: authenticated ? session : {} }),
  )
}
async function prepare(page: Page) {
  await page.goto('/#checkout')
  await page.getByRole('button', { name: 'Revisar preços e disponibilidade' }).click()
  await expect(page.getByRole('button', { name: 'Confirmar pedido e reservar itens' })).toBeVisible()
}

test('retirada, confirmação única, limpeza do carrinho e cancelamento', async ({ page }) => {
  await setup(page)
  let created = 0
  let cancelled = false
  await page.route('**/api/checkout/review', async (route) => {
    expect(route.request().postDataJSON()).toEqual({
      items: [{ variantId: 11, quantity: 2 }],
      fulfillmentMethod: 'PICKUP',
      recipientName: user.name,
      deliveryAddress: null,
      deliveryZone: null,
    })
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    await route.fulfill({ json: review })
  })
  await page.route('**/api/orders', async (route) => {
    if (route.request().method() !== 'POST') return route.fulfill({ json: [order] })
    created++
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    expect(route.request().postDataJSON().reviewHash).toBe(review.reviewHash)
    await new Promise((resolve) => setTimeout(resolve, 100))
    await route.fulfill({ status: 201, json: order })
  })
  await page.route('**/api/orders/9', (route) =>
    route.fulfill({ json: { ...order, status: cancelled ? 'CANCELLED' : 'PENDING_PAYMENT' } }),
  )
  await page.route('**/api/orders/9/cancel', async (route) => {
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    cancelled = true
    await route.fulfill({ json: { ...order, status: 'CANCELLED' } })
  })
  await prepare(page)
  await page
    .getByRole('button', { name: 'Confirmar pedido e reservar itens' })
    .evaluate((element: HTMLButtonElement) => {
      element.click()
      element.click()
    })
  await expect(page.getByRole('heading', { name: 'Pedido #9', exact: true })).toBeVisible()
  expect(created).toBe(1)
  await expect(page.getByRole('status').filter({ hasText: 'Aguardando pagamento' })).toBeVisible()
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('casa.cart.v1')!).items)).toEqual([])
  expect(await page.evaluate(() => sessionStorage.getItem('casa.checkout.key.42'))).toBeNull()
  await page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Cancelado' })).toBeVisible()
  await expect(page.getByText('A reserva foi liberada.', { exact: false })).toBeVisible()
})

test('entrega discrimina taxa e edição invalida a revisão', async ({ page }, testInfo) => {
  await setup(page)
  await page.route('**/api/checkout/review', async (route) => {
    const body = route.request().postDataJSON()
    expect(body.deliveryZone).toBe('NEIGHBORHOODS')
    expect(body.deliveryAddress).toBe('Rua das Artes, 120')
    await route.fulfill({ json: { ...review, ...body, items: [line], shippingFee: 25, total: 164.8 } })
  })
  await page.goto('/#checkout')
  await page.getByLabel('Recebimento', { exact: true }).selectOption('DELIVERY')
  await page.getByLabel('Zona de entrega', { exact: true }).selectOption('NEIGHBORHOODS')
  await page.getByLabel('Endereço de entrega', { exact: true }).fill('Rua das Artes, 120')
  await page.getByRole('button', { name: 'Revisar preços e disponibilidade' }).click()
  await expect(page.getByRole('region', { name: 'Revisão do pedido' })).toContainText('164,80')
  await page.screenshot({ path: testInfo.outputPath('checkout-desktop.png'), fullPage: true })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.screenshot({ path: testInfo.outputPath('checkout-mobile.png'), fullPage: true })
  await page.getByLabel('Nome do destinatário').fill('Outro destinatário')
  await expect(page.getByRole('button', { name: 'Confirmar pedido e reservar itens' })).toHaveCount(0)
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('visitante volta ao checkout após login com carrinho preservado', async ({ page }) => {
  await setup(page, false)
  let authenticated = false
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ status: authenticated ? 200 : 401, json: authenticated ? session : {} }),
  )
  await page.route('**/api/auth/login', async (route) => {
    authenticated = true
    await route.fulfill({ json: session })
  })
  await page.goto('/#checkout')
  await page.getByRole('link', { name: 'Entrar na conta', exact: true }).click()
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill('Uma frase longa para teste!')
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await expect(page).toHaveURL(/#checkout$/)
  await expect(page.getByLabel('Nome do destinatário')).toHaveValue(user.name)
  await expect(page.getByRole('link', { name: 'Carrinho (2)', exact: true })).toBeVisible()
})

test('condições alteradas exigem nova revisão e preservam o carrinho', async ({ page }) => {
  await setup(page)
  await page.route('**/api/checkout/review', (route) => route.fulfill({ json: review }))
  await page.route('**/api/orders', (route) =>
    route.fulfill({
      status: 409,
      json: { error: 'CHECKOUT_CHANGED', message: 'As condições mudaram. Revise novamente.' },
    }),
  )
  await prepare(page)
  await page.getByRole('button', { name: 'Confirmar pedido e reservar itens' }).click()
  await expect(page.getByRole('alert')).toContainText('condições mudaram')
  await expect(page.getByRole('button', { name: 'Confirmar pedido e reservar itens' })).toHaveCount(0)
  await expect(page.getByRole('link', { name: 'Carrinho (2)', exact: true })).toBeVisible()
})

test('confirmação sem resposta é recuperada pela chave sem segundo POST', async ({ page }) => {
  await setup(page)
  let requests = 0
  await page.route('**/api/checkout/review', (route) => route.fulfill({ json: review }))
  await page.route('**/api/orders', (route) => {
    requests++
    return route.abort()
  })
  await page.route('**/api/orders/by-key/*', (route) => route.fulfill({ json: order }))
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: order }))
  await prepare(page)
  await page.getByRole('button', { name: 'Confirmar pedido e reservar itens' }).click()
  await expect(page.getByRole('heading', { name: 'Pedido #9', exact: true })).toBeVisible()
  expect(requests).toBe(1)
})

test('chave de confirmação sobrevive à recarga após falha do servidor', async ({ page }) => {
  await setup(page)
  const keys: string[] = []
  await page.route('**/api/checkout/review', (route) => route.fulfill({ json: review }))
  await page.route('**/api/orders', (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    return route.fulfill({ status: 500, json: { message: 'Falha temporária.' } })
  })
  await prepare(page)
  await page.getByRole('button', { name: 'Confirmar pedido e reservar itens' }).click()
  await expect(page.getByRole('alert')).toContainText('Falha temporária')
  await page.reload()
  await page.getByRole('button', { name: 'Revisar preços e disponibilidade' }).click()
  await page.getByRole('button', { name: 'Confirmar pedido e reservar itens' }).click()
  await expect(page.getByRole('alert')).toContainText('Falha temporária')
  expect(keys).toHaveLength(2)
  expect(keys[0]).toBe(keys[1])
})
