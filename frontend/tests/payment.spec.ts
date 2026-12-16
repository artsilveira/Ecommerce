import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const user = { id: 42, name: 'Cliente do Pagamento', email: 'pagamento@exemplo.test', role: 'CUSTOMER' }
const session = { user, csrfToken: 'csrf-pagamento' }
const initialOrder = {
  id: 9,
  status: 'PENDING_PAYMENT',
  fulfillmentMethod: 'PICKUP',
  recipientName: user.name,
  subtotal: 69.9,
  shippingFee: 0,
  total: 69.9,
  createdAt: new Date().toISOString(),
  reservationExpiresAt: new Date(Date.now() + 1800000).toISOString(),
  items: [
    {
      variantId: 11,
      productName: 'Moldura Essencial',
      sku: 'WHITE-20X30',
      material: 'Madeira',
      finish: 'Branca',
      widthCm: 20,
      heightCm: 30,
      measurementReference: 'INTERNAL',
      quantity: 1,
      unitPrice: 69.9,
      lineTotal: 69.9,
    },
  ],
}
const attempt = (id: number, status: 'APPROVED' | 'DECLINED', method: 'PIX' | 'CARD' = 'PIX') => ({
  id,
  orderId: 9,
  paymentMethod: method,
  status,
  amount: 69.9,
  failureCode: status === 'DECLINED' ? 'SIMULATED_DECLINE' : undefined,
  createdAt: new Date().toISOString(),
})
async function setup(page: Page) {
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'SIMULATED' } }))
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: session }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: initialOrder }))
  await page.route('**/api/orders/9/payments', (route) => route.fulfill({ json: [] }))
}

test('aprovação confirma pedido e bloqueia cancelamento e nova tentativa', async ({ page }) => {
  await setup(page)
  let submissions = 0
  let history: ReturnType<typeof attempt>[] = []
  await page.route('**/api/orders/9/payments', (route) => route.fulfill({ json: history }))
  await page.route('**/api/orders/9/payments/simulate', async (route) => {
    submissions++
    expect(route.request().postDataJSON()).toEqual({ paymentMethod: 'PIX', outcome: 'APPROVED' })
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    await new Promise((resolve) => setTimeout(resolve, 100))
    history = [attempt(1, 'APPROVED')]
    await route.fulfill({
      status: 201,
      json: { payment: history[0], order: { ...initialOrder, status: 'CONFIRMED' }, replayed: false },
    })
  })
  await page.goto('/#order/9')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).evaluate((element: HTMLButtonElement) => {
    element.click()
    element.click()
  })
  await expect(page.getByRole('status').filter({ hasText: 'Pagamento simulado aprovado.' })).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
  await expect(page.getByText('Aprovado · Pix', { exact: true })).toBeVisible()
  expect(submissions).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.payment.key.42.9'))).toBeNull()
})

test('recusa mantém reserva e nova tentativa usa outra chave', async ({ page }, testInfo) => {
  await setup(page)
  const keys: string[] = []
  let history: ReturnType<typeof attempt>[] = []
  await page.route('**/api/orders/9/payments', (route) => route.fulfill({ json: history }))
  await page.route('**/api/orders/9/payments/simulate', async (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    const body = route.request().postDataJSON()
    const payment = attempt(keys.length, body.outcome, body.paymentMethod)
    history = [payment, ...history]
    await route.fulfill({
      status: 201,
      json: {
        payment,
        order: { ...initialOrder, status: body.outcome === 'APPROVED' ? 'CONFIRMED' : 'PENDING_PAYMENT' },
        replayed: false,
      },
    })
  })
  await page.goto('/#order/9')
  await page.getByLabel('Forma de pagamento', { exact: true }).selectOption('CARD')
  await page.getByLabel('Resultado da simulação', { exact: true }).selectOption('DECLINED')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Pagamento simulado recusado' })).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: 'Aguardando pagamento' })).toBeVisible()
  await expect(page.getByText('Recusado · Cartão à vista', { exact: true })).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: testInfo.outputPath('payment-mobile.png'), fullPage: true })
  await page.getByLabel('Resultado da simulação', { exact: true }).selectOption('APPROVED')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  expect(keys).toHaveLength(2)
  expect(keys[0]).not.toBe(keys[1])
})

test('resposta perdida é recuperada sem segundo pagamento', async ({ page }) => {
  await setup(page)
  let submissions = 0
  await page.route('**/api/orders/9/payments/simulate', (route) => {
    submissions++
    return route.abort()
  })
  await page.route('**/api/orders/9/payments/by-key/*', (route) =>
    route.fulfill({
      json: { payment: attempt(1, 'APPROVED'), order: { ...initialOrder, status: 'CONFIRMED' }, replayed: true },
    }),
  )
  await page.goto('/#order/9')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  expect(submissions).toBe(1)
})

test('erro preserva confirmação após recarga e não coleta dados bancários', async ({ page }) => {
  await setup(page)
  const keys: string[] = []
  await page.route('**/api/orders/9/payments/simulate', (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    return route.fulfill({ status: 500, json: { message: 'Falha temporária no pagamento simulado.' } })
  })
  await page.goto('/#order/9')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('Falha temporária')
  await page.reload()
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('Falha temporária')
  expect(keys).toHaveLength(2)
  expect(keys[0]).toBe(keys[1])
  await expect(page.getByRole('region', { name: 'Pagamento simulado', exact: true }).locator('input')).toHaveCount(0)
})

test('pedido expirado é atualizado e impede nova simulação', async ({ page }) => {
  await setup(page)
  let expired = false
  await page.route('**/api/orders/9', (route) =>
    route.fulfill({ json: { ...initialOrder, status: expired ? 'EXPIRED' : 'PENDING_PAYMENT' } }),
  )
  await page.route('**/api/orders/9/payments/simulate', (route) => {
    expired = true
    return route.fulfill({ status: 409, json: { error: 'ORDER_EXPIRED', message: 'A reserva expirou.' } })
  })
  await page.goto('/#order/9')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('A reserva expirou')
  await expect(page.getByRole('status').filter({ hasText: 'Reserva expirada' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
})

test('armazenamento temporário bloqueado impede confirmação sem chave', async ({ page }) => {
  await setup(page)
  let submissions = 0
  await page.route('**/api/orders/9/payments/simulate', (route) => {
    submissions++
    return route.fulfill({ status: 500 })
  })
  await page.goto('/#order/9')
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).waitFor()
  await page.evaluate(() => {
    Storage.prototype.setItem = () => {
      throw new DOMException('Blocked')
    }
  })
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('armazenamento temporário')
  expect(submissions).toBe(0)
})

test('pedido cancelado mostra histórico sem formulário de pagamento', async ({ page }) => {
  await setup(page)
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: { ...initialOrder, status: 'CANCELLED' } }))
  await page.route('**/api/orders/9/payments', (route) => route.fulfill({ json: [attempt(1, 'DECLINED')] }))
  await page.goto('/#order/9')
  await expect(page.getByText('Recusado · Pix', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('com Mercado Pago o cliente vai para o pagamento e o retorno confirma o pedido', async ({ page }) => {
  await setup(page)
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'MERCADO_PAGO' } }))
  let approved = false
  const syncs: string[] = []
  await page.route('**/api/orders/9/payments/sync', (route) => {
    syncs.push(route.request().headers()['x-csrf-token'])
    return route.fulfill({ json: { ...initialOrder, status: approved ? 'CONFIRMED' : 'PENDING_PAYMENT' } })
  })
  await page.route('**/api/orders/9/payments', (route) =>
    route.fulfill({
      json: approved ? [{ ...attempt(1, 'APPROVED', 'CARD'), provider: 'MERCADO_PAGO' }] : [],
    }),
  )
  await page.route('**/api/orders/9/payments/checkout', (route) =>
    route.fulfill({
      status: 201,
      json: { checkoutUrl: 'https://pagamento.exemplo.test/checkout?pref_id=9' },
    }),
  )
  await page.route('https://pagamento.exemplo.test/**', (route) =>
    route.fulfill({ contentType: 'text/html', body: '<h1>Mercado Pago de teste</h1>' }),
  )
  await page.goto('/#order/9')
  await expect(page.getByRole('heading', { name: 'Pagar com Mercado Pago' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
  await expect.poll(() => syncs.length).toBe(1)
  expect(syncs[0]).toBe(session.csrfToken)
  await page.getByRole('button', { name: 'Já paguei, atualizar status' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Ainda não recebemos a aprovação' })).toBeVisible()
  await page.getByRole('button', { name: 'Pagar com Mercado Pago' }).click()
  await expect(page.getByRole('heading', { name: 'Mercado Pago de teste' })).toBeVisible()

  approved = true
  await page.goto('/pagamento/9?collection_status=approved&external_reference=pedido-9')
  await expect(page).toHaveURL(/\/#order\/9$/)
  await expect(page.getByRole('status').filter({ hasText: 'Pagamento aprovado pelo Mercado Pago.' })).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  await expect(page.getByText('Aprovado · Cartão', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Pagar com Mercado Pago' })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: 'Pagamento pelo Mercado Pago' })).toBeVisible()
  await expect(page.getByText(/^Tentativa 1 ·/)).toBeVisible()
})
