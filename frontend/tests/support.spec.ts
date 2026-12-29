import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const customer = { id: 3, name: 'Carla', email: 'carla@exemplo.test', role: 'CUSTOMER' }
const item = {
  variantId: 11,
  productName: 'Moldura Lisboa',
  sku: 'LIS-30X40',
  material: 'Madeira',
  finish: 'Natural',
  widthCm: 30,
  heightCm: 40,
  measurementReference: 'INTERNAL',
  quantity: 2,
  unitPrice: 89.9,
  lineTotal: 179.8,
}
const order = {
  id: 9,
  status: 'COMPLETED',
  fulfillmentMethod: 'PICKUP',
  recipientName: 'Carla',
  subtotal: 179.8,
  shippingFee: 0,
  total: 179.8,
  createdAt: '2026-12-10T12:00:00Z',
  reservationExpiresAt: '2026-12-10T12:30:00Z',
  items: [item],
}
const refund = {
  id: 4,
  paymentAttemptId: 2,
  supportRequestId: 5,
  amount: 179.8,
  status: 'APPROVED',
  reason: 'Solicitação de atendimento #5: Reembolso integral.',
  createdAt: '2026-12-15T15:00:00Z',
}
const request = {
  id: 5,
  orderId: 9,
  requestType: 'DAMAGE',
  description: 'Vidro trincado.',
  status: 'OPEN',
  createdAt: '2026-12-15T13:00:00Z',
  target: { status: 'COMPLETED', fulfillmentMethod: 'PICKUP', total: 179.8, paid: 179.8, refunded: 0 },
  refunds: [],
}
async function setup(page: Page, role = 'CUSTOMER') {
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'SIMULATED' } }))
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { user: { ...customer, role }, csrfToken: 'csrf-support' } }),
  )
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/orders/9/payments', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/orders', (route) =>
    route.fulfill({ json: [order, { ...order, id: 8, status: 'PENDING_PAYMENT' }] }),
  )
  await page.route('**/api/custom-orders?page=1', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 20, hasNext: false } }),
  )
}

test('cliente abre solicitação a partir do pedido com uma única confirmação', async ({ page }) => {
  await setup(page)
  const keys: string[] = []
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: order }))
  await page.route('**/api/orders/9/refunds', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/support-requests', async (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-support')
    expect(route.request().postDataJSON()).toEqual({
      orderId: 9,
      customOrderId: null,
      requestType: 'DAMAGE',
      description: 'Vidro trincado.',
    })
    await new Promise((resolve) => setTimeout(resolve, 150))
    return route.fulfill({ status: 201, json: { request, replayed: false } })
  })
  await page.route('**/api/support-requests/5', (route) => route.fulfill({ json: request }))
  await page.goto('/#order/9')
  await page.getByRole('link', { name: /Abrir solicitação/ }).click()
  await expect(page).toHaveURL(/#support\/new\/order\/9$/)
  await expect(page.getByLabel('Pedido ou encomenda')).toHaveValue('order:9')
  await expect(page.getByLabel('Pedido ou encomenda').locator('option')).toHaveCount(2)
  await page.getByLabel('Assunto').selectOption('DAMAGE')
  await page.getByLabel('Descrição').fill('Vidro trincado.')
  await page.getByRole('button', { name: 'Enviar solicitação' }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page).toHaveURL(/#support\/5$/)
  await expect(page.getByRole('heading', { name: 'Solicitação #5' })).toBeVisible()
  await expect(page.getByText('Recebida', { exact: true })).toBeVisible()
  await expect(page.getByText('A loja vai analisar sua solicitação.', { exact: false })).toBeVisible()
  expect(keys).toHaveLength(1)
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('resposta perdida recupera a solicitação pela mesma chave e recusa mostra o motivo', async ({ page }) => {
  await setup(page)
  const keys: string[] = []
  await page.route('**/api/support-requests', (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    return keys.length === 1
      ? route.abort()
      : route.fulfill({
          status: 409,
          json: {
            error: 'SUPPORT_REQUEST_ALREADY_OPEN',
            message: 'Já existe uma solicitação em andamento para este item.',
          },
        })
  })
  await page.route('**/api/support-requests/by-key/*', (route) => route.fulfill({ json: request }))
  await page.route('**/api/support-requests/5', (route) => route.fulfill({ json: request }))
  await page.goto('/#support/new')
  await page.getByLabel('Pedido ou encomenda').selectOption('order:9')
  await page.getByLabel('Descrição').fill('Vidro trincado.')
  await page.getByRole('button', { name: 'Enviar solicitação' }).click()
  await expect(page).toHaveURL(/#support\/5$/)
  await page.goto('/#support/new')
  await page.getByLabel('Pedido ou encomenda').selectOption('order:9')
  await page.getByLabel('Descrição').fill('Outra mensagem.')
  await page.getByRole('button', { name: 'Enviar solicitação' }).click()
  await expect(page.getByRole('alert')).toContainText('Já existe uma solicitação')
  expect(keys[1]).not.toBe(keys[0])
})

test('admin inicia análise e decide com reembolso e reposição', async ({ page }) => {
  await setup(page, 'ADMIN')
  let current: object = { ...request, requestType: 'CANCELLATION', customer }
  let body: unknown
  await page.route('**/api/admin/support-requests?*', (route) =>
    route.fulfill({ json: { items: [current], page: 1, pageSize: 20, hasNext: false } }),
  )
  await page.route('**/api/admin/support-requests/5', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/support-requests/5/review', (route) => {
    current = { ...current, status: 'UNDER_REVIEW' }
    return route.fulfill({ json: { request: current, replayed: false } })
  })
  await page.route('**/api/admin/support-requests/5/decision', (route) => {
    body = route.request().postDataJSON()
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    current = {
      ...current,
      status: 'RESOLVED',
      resolution: 'Reembolso integral.',
      resolvedBy: 'Operador',
      resolvedAt: '2026-12-15T15:00:00Z',
      target: { ...request.target, status: 'CANCELLED', refunded: 179.8 },
      refunds: [refund],
    }
    return route.fulfill({ status: 201, json: { request: current, replayed: false } })
  })
  await page.goto('/#admin/support')
  await expect(page.getByText('carla@exemplo.test', { exact: false })).toBeVisible()
  await page.getByRole('link', { name: /Solicitação #5/ }).click()
  await page.getByRole('button', { name: 'Iniciar análise' }).click()
  await expect(page.getByText('Análise iniciada.')).toBeVisible()
  await expect(page.getByText('Em análise', { exact: true })).toBeVisible()
  await page.getByLabel('Resposta para o cliente').fill('Reembolso integral.')
  await page.getByLabel(/Devolver o dinheiro ao cliente/).check()
  await expect(page.getByLabel('Colocar as peças de volta no estoque para vender de novo')).toBeChecked()
  await page.getByRole('button', { name: 'Registrar decisão' }).click()
  await expect(page.getByText('Decisão registrada.')).toBeVisible()
  expect(body).toEqual({
    expectedStatus: 'UNDER_REVIEW',
    decision: 'RESOLVED',
    resolution: 'Reembolso integral.',
    refund: true,
    restock: true,
  })
  await expect(page.getByText('Resolvida', { exact: true })).toBeVisible()
  await expect(page.getByText('Reembolso simulado · Aprovado')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Registrar decisão' })).toHaveCount(0)
})

test('avaria não oferece reposição e recusa não envia reembolso', async ({ page }) => {
  await setup(page, 'ADMIN')
  let body: unknown
  await page.route('**/api/admin/support-requests/5', (route) => route.fulfill({ json: { ...request, customer } }))
  await page.route('**/api/admin/support-requests/5/decision', (route) => {
    body = route.request().postDataJSON()
    return route.fulfill({
      status: 409,
      json: { error: 'SUPPORT_REQUEST_STATUS_CHANGED', message: 'A solicitação foi atualizada por outra operação.' },
    })
  })
  await page.goto('/#admin/support/5')
  await page.getByLabel(/Devolver o dinheiro ao cliente/).check()
  await expect(page.getByLabel('Colocar as peças de volta no estoque para vender de novo')).toHaveCount(0)
  await expect(page.getByText('Peças avariadas não voltam ao estoque automaticamente.', { exact: false })).toBeVisible()
  await page.getByLabel('Decisão', { exact: true }).selectOption('REJECTED')
  await page.getByLabel('Resposta para o cliente').fill('Avaria causada após a retirada.')
  await page.getByRole('button', { name: 'Registrar decisão' }).click()
  await expect(page.getByRole('alert')).toContainText('atualizada por outra operação')
  expect(body).toEqual({
    expectedStatus: 'OPEN',
    decision: 'REJECTED',
    resolution: 'Avaria causada após a retirada.',
    refund: false,
    restock: false,
  })
})

test('admin cancela pedido pago antes da preparação e cliente vê o reembolso', async ({ page }) => {
  await setup(page, 'ADMIN')
  let body: unknown
  const detail = {
    order: { ...order, status: 'CONFIRMED' },
    customer,
    history: [],
    allowedTransitions: ['PREPARING'],
    refunds: [],
  }
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: detail }))
  await page.route('**/api/admin/orders/9/cancellation', (route) => {
    body = route.request().postDataJSON()
    return route.fulfill({
      status: 201,
      json: {
        detail: {
          ...detail,
          order: { ...detail.order, status: 'CANCELLED' },
          allowedTransitions: [],
          refunds: [{ ...refund, supportRequestId: undefined, reason: 'Cliente desistiu.' }],
        },
        replayed: false,
      },
    })
  })
  await page.goto('/#admin/order/9')
  await page.getByLabel('Motivo do cancelamento').fill('Cliente desistiu.')
  await page.getByRole('button', { name: 'Cancelar e reembolsar' }).click()
  await expect(page.getByText('Pedido cancelado com reembolso simulado.')).toBeVisible()
  expect(body).toEqual({ expectedStatus: 'CONFIRMED', reason: 'Cliente desistiu.' })
  await expect(page.getByText('Reembolso simulado · Aprovado')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancelar e reembolsar' })).toHaveCount(0)
  await page.unrouteAll({ behavior: 'ignoreErrors' })
  await setup(page)
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: { ...order, status: 'CANCELLED' } }))
  await page.route('**/api/orders/9/refunds', (route) =>
    route.fulfill({ json: [{ ...refund, reason: 'Cliente desistiu.' }] }),
  )
  await page.goto('/#order/9')
  await expect(page.getByText('Pedido cancelado pela loja com reembolso simulado registrado.')).toBeVisible()
  await expect(page.getByText('A reserva foi liberada', { exact: false })).toHaveCount(0)
  await expect(page.getByRole('link', { name: /Abrir solicitação/ })).toHaveCount(0)
})

test('estorno pelo Mercado Pago aparece em processamento para a loja e para o cliente', async ({ page }) => {
  await setup(page, 'ADMIN')
  const pending = {
    ...refund,
    supportRequestId: undefined,
    reason: 'Cliente desistiu.',
    status: 'PENDING',
    provider: 'MERCADO_PAGO',
  }
  const detail = {
    order: { ...order, status: 'CONFIRMED' },
    customer,
    history: [],
    allowedTransitions: ['PREPARING'],
    refunds: [],
  }
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: detail }))
  await page.route('**/api/admin/orders/9/cancellation', (route) =>
    route.fulfill({
      status: 201,
      json: {
        detail: {
          ...detail,
          order: { ...detail.order, status: 'CANCELLED' },
          allowedTransitions: [],
          refunds: [pending],
        },
        replayed: false,
      },
    }),
  )
  await page.goto('/#admin/order/9')
  await expect(page.getByText('Pagamentos feitos pelo Mercado Pago são estornados automaticamente.')).toBeVisible()
  await page.getByLabel('Motivo do cancelamento').fill('Cliente desistiu.')
  await page.getByRole('button', { name: 'Cancelar e reembolsar' }).click()
  await expect(page.getByText('Pedido cancelado. O estorno pelo Mercado Pago está em processamento.')).toBeVisible()
  await expect(page.getByText('Estorno pelo Mercado Pago · Em processamento')).toBeVisible()
  await expect(page.getByText('Ambiente de demonstração: nenhum valor real foi devolvido.')).toHaveCount(0)
  await page.unrouteAll({ behavior: 'ignoreErrors' })
  await setup(page)
  await page.route('**/api/orders/9', (route) => route.fulfill({ json: { ...order, status: 'CANCELLED' } }))
  await page.route('**/api/orders/9/refunds', (route) =>
    route.fulfill({
      json: [{ ...pending, status: 'DECLINED', failureCode: 'Mercado Pago recusou o estorno (400)' }],
    }),
  )
  await page.goto('/#order/9')
  await expect(page.getByText(/^Pedido cancelado pela loja. O valor é devolvido pelo Mercado Pago/)).toBeVisible()
  await expect(page.getByText('Estorno pelo Mercado Pago · Recusado')).toBeVisible()
  await expect(
    page.getByText('A loja vai devolver o valor pelo painel do Mercado Pago.', { exact: false }),
  ).toBeVisible()
  await expect(page.getByText('Mercado Pago recusou o estorno (400)')).toHaveCount(0)
})

test('cliente cancela encomenda antes do sinal com confirmação', async ({ page }) => {
  await setup(page)
  let calls = 0
  const custom = {
    id: 31,
    quoteId: 9,
    revisionNumber: 1,
    status: 'AWAITING_DEPOSIT',
    productType: 'MIRROR',
    specifications: 'Espelho.',
    fulfillmentMethod: 'PICKUP',
    recipientName: 'Carla',
    productionPrice: 206.5,
    productionDays: 10,
    shippingFee: 0,
    total: 206.5,
    depositPercentage: 50,
    depositAmount: 103.25,
    balanceAmount: 103.25,
    createdAt: '2026-12-15T13:00:00Z',
    payments: [],
    refunds: [],
    history: [{ newStatus: 'AWAITING_DEPOSIT', reason: 'Proposta aprovada.', createdAt: '2026-12-15T13:00:00Z' }],
  }
  await page.route('**/api/custom-orders/31', (route) => route.fulfill({ json: custom }))
  await page.route('**/api/custom-orders/31/cancel', (route) => {
    calls++
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-support')
    return route.fulfill({
      json: {
        ...custom,
        status: 'CANCELLED',
        history: [
          ...custom.history,
          {
            previousStatus: 'AWAITING_DEPOSIT',
            newStatus: 'CANCELLED',
            reason: 'Encomenda cancelada pelo cliente antes do pagamento do sinal.',
            createdAt: '2026-12-15T14:00:00Z',
          },
        ],
      },
    })
  })
  await page.goto('/#custom-order/31')
  await page.getByRole('button', { name: 'Cancelar encomenda antes do sinal' }).click()
  await page.getByRole('button', { name: 'Manter encomenda' }).click()
  expect(calls).toBe(0)
  await page.getByRole('button', { name: 'Cancelar encomenda antes do sinal' }).click()
  await page.getByRole('button', { name: 'Confirmar cancelamento' }).click()
  await expect(page.getByText('Encomenda cancelada. Nenhum valor foi cobrado.')).toBeVisible()
  await expect(page.getByText('Cancelada', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Pagar sinal' })).toHaveCount(0)
  expect(calls).toBe(1)
})
