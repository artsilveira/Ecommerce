import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'
const user = { id: 3, name: 'Bruno', email: 'bruno@exemplo.test', role: 'CUSTOMER' }
const quote = {
  id: 9,
  productType: 'MIRROR',
  widthCm: 50,
  heightCm: 70,
  measurementReference: 'INTERNAL',
  desiredFinish: 'Dourado',
  requiresPrinting: false,
  notes: 'Espelho para sala.',
  status: 'RESPONDED',
  createdAt: '2026-12-15T12:00:00Z',
  requiresManualReview: false,
  customer: { id: 3, name: 'Bruno', email: 'bruno@exemplo.test' },
}
const proposal = {
  id: 12,
  revisionNumber: 2,
  createdBy: 7,
  actorName: 'Operador',
  specifications: 'Espelho dourado 50 x 70 cm.',
  components: [{ description: 'Peça', amount: 206.5 }],
  productionPrice: 206.5,
  productionDays: 10,
  depositPercentage: 50,
  createdAt: '2026-12-15T12:00:00Z',
  validUntil: '2026-12-22T12:00:00Z',
  expired: false,
}
const page1 = {
  quoteId: 9,
  quoteStatus: 'RESPONDED',
  latestRevision: 2,
  items: [proposal],
  page: 1,
  pageSize: 10,
  hasNext: false,
  validityDays: 7,
  depositPercentage: 50,
}
const hash = 'b'.repeat(64)
const review = {
  quoteId: 9,
  revisionNumber: 2,
  fulfillmentMethod: 'PICKUP',
  recipientName: 'Bruno',
  productionPrice: 206.5,
  productionDays: 10,
  shippingFee: 0,
  total: 206.5,
  depositPercentage: 50,
  depositAmount: 103.25,
  balanceAmount: 103.25,
  validUntil: '2026-12-22T12:00:00Z',
  reviewHash: hash,
}
const order = {
  id: 31,
  quoteId: 9,
  revisionNumber: 2,
  status: 'AWAITING_DEPOSIT',
  productType: 'MIRROR',
  specifications: 'Espelho dourado 50 x 70 cm.',
  fulfillmentMethod: 'PICKUP',
  recipientName: 'Bruno',
  productionPrice: 206.5,
  productionDays: 10,
  shippingFee: 0,
  total: 206.5,
  depositPercentage: 50,
  depositAmount: 103.25,
  balanceAmount: 103.25,
  createdAt: '2026-12-15T13:00:00Z',
  productionStartedAt: null,
  expectedReadyDate: null,
  payments: [],
  history: [
    {
      newStatus: 'AWAITING_DEPOSIT',
      reason: 'Proposta versão 2 aprovada pelo cliente; encomenda aguardando sinal.',
      createdAt: '2026-12-15T13:00:00Z',
    },
  ],
}
async function setup(page: Page, role = 'CUSTOMER', proposals: object = page1) {
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { user: { ...user, role }, csrfToken: 'csrf-approval' } }),
  )
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'SIMULATED' } }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/checkout/options', (route) =>
    route.fulfill({ json: { pickupFee: 0, centralFee: 15, neighborhoodsFee: 25 } }),
  )
  await page.route('**/api/**/quotes/9', (route) => route.fulfill({ json: quote }))
  await page.route('**/api/**/quotes/9/proposals?*', (route) => route.fulfill({ json: proposals }))
  await page.route('**/api/**/custom-orders/31', (route) =>
    route.fulfill({
      json:
        role === 'ADMIN'
          ? {
              ...order,
              customer: quote.customer,
              allowedTransitions: [],
              history: [{ ...order.history[0], performedBy: 'Bruno' }],
            }
          : order,
    }),
  )
}
test('cliente revisa sinal e saldo, aprova uma vez e acompanha a encomenda', async ({ page }) => {
  await setup(page)
  let approvals = 0
  let key = ''
  await page.route('**/api/quotes/9/approval/review', (route) => {
    expect(route.request().postDataJSON()).toEqual({
      revisionNumber: 2,
      fulfillmentMethod: 'PICKUP',
      recipientName: 'Bruno',
      deliveryZone: null,
      deliveryAddress: null,
    })
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-approval')
    return route.fulfill({ json: review })
  })
  await page.route('**/api/quotes/9/approval', async (route) => {
    approvals++
    key = route.request().headers()['idempotency-key']
    expect(route.request().postDataJSON()).toEqual({
      revisionNumber: 2,
      fulfillmentMethod: 'PICKUP',
      recipientName: 'Bruno',
      deliveryZone: null,
      deliveryAddress: null,
      reviewHash: hash,
    })
    await new Promise((resolve) => setTimeout(resolve, 200))
    return route.fulfill({ status: 201, json: { order, replayed: false } })
  })
  await page.goto('/#quote/9')
  await page.getByRole('button', { name: 'Revisar total, sinal e saldo' }).click()
  const summary = page.getByLabel('Revisão da encomenda')
  await expect(summary).toContainText('Sinal (50%)')
  await expect(summary).toContainText('103,25')
  await expect(summary).toContainText('206,50')
  await page.getByRole('button', { name: 'Aprovar proposta e criar encomenda' }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page).toHaveURL(/#custom-order\/31$/)
  await expect(page.getByRole('heading', { name: 'Encomenda #31' })).toBeVisible()
  await expect(page.getByText('Aguardando sinal', { exact: true }).first()).toBeVisible()
  await expect(page.getByText('Espelho dourado 50 x 70 cm.')).toBeVisible()
  expect(approvals).toBe(1)
  expect(key).toMatch(/^[0-9a-f-]{36}$/)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.approval.pending.3.9'))).toBeNull()
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
test('entrega envia zona e endereço e resposta perdida recupera pela mesma chave', async ({ page }) => {
  await setup(page)
  let calls = 0
  const keys: string[] = []
  await page.route('**/api/quotes/9/approval/review', (route) => {
    expect(route.request().postDataJSON()).toMatchObject({
      fulfillmentMethod: 'DELIVERY',
      deliveryZone: 'NEIGHBORHOODS',
      deliveryAddress: 'Rua das Flores, 10',
    })
    return route.fulfill({
      json: {
        ...review,
        fulfillmentMethod: 'DELIVERY',
        deliveryZone: 'NEIGHBORHOODS',
        deliveryAddress: 'Rua das Flores, 10',
        shippingFee: 25,
        total: 231.5,
        depositAmount: 115.75,
        balanceAmount: 115.75,
      },
    })
  })
  await page.route('**/api/quotes/9/approval', (route) => {
    calls++
    keys.push(route.request().headers()['idempotency-key'])
    return route.abort()
  })
  await page.route('**/api/custom-orders/by-key/*', (route) => {
    const key = route.request().url().split('/').pop()!
    return keys.length === 1
      ? route.fulfill({ status: 404, json: { error: 'CUSTOM_ORDER_NOT_FOUND', message: 'Encomenda não encontrada.' } })
      : route.fulfill({ json: { ...order, id: 31, key } })
  })
  await page.goto('/#quote/9')
  await page.getByLabel('Recebimento da encomenda').selectOption('DELIVERY')
  await page.getByLabel('Zona de entrega').selectOption('NEIGHBORHOODS')
  await page.getByLabel('Endereço de entrega').fill('Rua das Flores, 10')
  await page.getByRole('button', { name: 'Revisar total, sinal e saldo' }).click()
  await expect(page.getByLabel('Revisão da encomenda')).toContainText('115,75')
  await page.getByRole('button', { name: 'Aprovar proposta e criar encomenda' }).click()
  await expect(page.getByRole('alert')).toContainText('Encomenda não encontrada')
  await page.reload()
  await expect(page.getByText('Aprovação pendente de confirmação')).toBeVisible()
  await page.getByRole('button', { name: 'Recuperar aprovação' }).click()
  await expect(page).toHaveURL(/#custom-order\/31$/)
  expect(calls).toBe(2)
  expect(keys[0]).toBe(keys[1])
})
test('proposta vencida no servidor limpa a confirmação e atualiza o orçamento', async ({ page }) => {
  await setup(page)
  await page.route('**/api/quotes/9/approval/review', (route) => route.fulfill({ json: review }))
  await page.route('**/api/quotes/9/approval', (route) =>
    route.fulfill({
      status: 409,
      json: {
        error: 'PROPOSAL_EXPIRED',
        message: 'A validade desta proposta terminou. Solicite uma nova versão à loja.',
      },
    }),
  )
  await page.goto('/#quote/9')
  await page.getByRole('button', { name: 'Revisar total, sinal e saldo' }).click()
  await page.getByRole('button', { name: 'Aprovar proposta e criar encomenda' }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'validade desta proposta terminou' }).first()).toBeVisible()
  expect(await page.evaluate(() => sessionStorage.getItem('casa.approval.pending.3.9'))).toBeNull()
})
test('proposta expirada ou versão anterior não oferece aprovação; orçamento aprovado leva à encomenda', async ({
  page,
}) => {
  await setup(page, 'CUSTOMER', { ...page1, items: [{ ...proposal, expired: true }] })
  await page.goto('/#quote/9')
  await expect(page.getByText('Validade encerrada', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Revisar total, sinal e saldo' })).toHaveCount(0)
  await page.unrouteAll({ behavior: 'ignoreErrors' })
  await setup(page, 'CUSTOMER', { ...page1, quoteStatus: 'APPROVED' })
  await page.route('**/api/quotes/9/custom-order', (route) => route.fulfill({ json: order }))
  await page.reload()
  await expect(page.getByText('Proposta aprovada · Encomenda #31')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Revisar total, sinal e saldo' })).toHaveCount(0)
  await page.getByRole('link', { name: 'Acompanhar encomenda' }).click()
  await expect(page).toHaveURL(/#custom-order\/31$/)
})
test('admin lista encomendas por situação e vê cliente e histórico', async ({ page }) => {
  await setup(page, 'ADMIN')
  const queries: string[] = []
  await page.route('**/api/admin/custom-orders?*', (route) => {
    queries.push(new URL(route.request().url()).search)
    return route.fulfill({
      json: { items: [{ ...order, customer: quote.customer, history: [] }], page: 1, pageSize: 20, hasNext: false },
    })
  })
  await page.goto('/#admin/custom-orders')
  await expect(page.getByRole('heading', { name: 'Encomenda #31' })).toBeVisible()
  await page.getByLabel('Situação da encomenda').selectOption('AWAITING_DEPOSIT')
  await page.getByRole('button', { name: 'Filtrar encomendas' }).click()
  await expect.poll(() => queries.at(-1)).toBe('?page=1&status=AWAITING_DEPOSIT')
  await page.getByRole('link', { name: /Encomenda #31/ }).click()
  await expect(page.getByText('bruno@exemplo.test')).toBeVisible()
  await expect(page.getByText(/Bruno$/).last()).toBeVisible()
  await expect(page.getByText('Aguardando o pagamento simulado do sinal pelo cliente.')).toBeVisible()
})
test('cliente paga o sinal, a produção começa e depois paga o saldo', async ({ page }) => {
  await setup(page)
  const keys: string[] = []
  let current: object = order
  const deposit = {
    id: 1,
    customOrderId: 31,
    installment: 'DEPOSIT',
    paymentMethod: 'PIX',
    status: 'APPROVED',
    amount: 103.25,
    createdAt: '2026-12-15T14:00:00Z',
  }
  const producing = {
    ...order,
    status: 'IN_PRODUCTION',
    productionStartedAt: '2026-12-15T14:00:00Z',
    expectedReadyDate: '2026-12-29',
    payments: [deposit],
  }
  await page.unroute('**/api/**/custom-orders/31')
  await page.route('**/api/custom-orders/31', (route) => route.fulfill({ json: current }))
  await page.route('**/api/custom-orders/31/payments/simulate', async (route) => {
    keys.push(route.request().headers()['idempotency-key'])
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-approval')
    expect(route.request().postDataJSON()).toEqual({ paymentMethod: 'PIX', outcome: 'APPROVED' })
    await new Promise((resolve) => setTimeout(resolve, 150))
    return route.fulfill({ status: 201, json: { payment: deposit, order: producing, replayed: false } })
  })
  await page.goto('/#custom-order/31')
  await expect(page.getByRole('heading', { name: 'Pagar sinal' })).toBeVisible()
  await expect(page.getByText('Valor do sinal:')).toContainText('103,25')
  await page.getByRole('button', { name: 'Simular pagamento do sinal' }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page.getByText('Em produção', { exact: true }).first()).toBeVisible()
  await expect(page.getByText(/Previsão de conclusão: 29 de dezembro de 2026/)).toBeVisible()
  await expect(page.getByText('Sinal · Aprovado · Pix')).toBeVisible()
  await expect(
    page.getByRole('status').filter({ hasText: 'Sinal aprovado. A produção da sua peça começou.' }),
  ).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Pagar sinal' })).toHaveCount(0)
  expect(keys).toHaveLength(1)
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  expect(await page.evaluate(() => Object.keys(sessionStorage).filter((key) => key.includes('payment')))).toEqual([])
  current = { ...producing, status: 'AWAITING_BALANCE' }
  await page.unroute('**/api/custom-orders/31/payments/simulate')
  await page.route('**/api/custom-orders/31/payments/simulate', (route) => {
    expect(route.request().postDataJSON()).toEqual({ paymentMethod: 'CARD', outcome: 'DECLINED' })
    return route.fulfill({
      status: 201,
      json: {
        payment: {
          ...deposit,
          id: 2,
          installment: 'BALANCE',
          paymentMethod: 'CARD',
          status: 'DECLINED',
          failureCode: 'SIMULATED_DECLINE',
        },
        order: current,
        replayed: false,
      },
    })
  })
  await page.getByRole('button', { name: 'Atualizar encomenda' }).click()
  await expect(page.getByRole('heading', { name: 'Pagar saldo' })).toBeVisible()
  await page.getByLabel('Forma de pagamento').selectOption('CARD')
  await page.getByLabel('Resultado da simulação').selectOption('DECLINED')
  await page.getByRole('button', { name: 'Simular pagamento do saldo' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Pagamento simulado recusado' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Pagar saldo' })).toBeVisible()
})
test('com Mercado Pago o cliente paga o sinal fora da loja e o retorno inicia a produção', async ({ page }) => {
  await setup(page)
  await page.route('**/api/payments/settings', (route) => route.fulfill({ json: { provider: 'MERCADO_PAGO' } }))
  let approved = false
  const syncs: string[] = []
  const deposit = {
    id: 40,
    customOrderId: 31,
    installment: 'DEPOSIT',
    paymentMethod: 'CARD',
    status: 'APPROVED',
    amount: 103.25,
    createdAt: '2026-12-15T14:00:00Z',
    provider: 'MERCADO_PAGO',
  }
  const producing = {
    ...order,
    status: 'IN_PRODUCTION',
    productionStartedAt: '2026-12-15T14:00:00Z',
    expectedReadyDate: '2026-12-29',
    payments: [deposit],
  }
  await page.route('**/api/custom-orders/31/payments/sync', (route) => {
    syncs.push(route.request().headers()['x-csrf-token'])
    expect(route.request().postData() ?? '').toBe('')
    return route.fulfill({ json: approved ? producing : order })
  })
  await page.route('**/api/custom-orders/31/payments/checkout', (route) =>
    route.fulfill({ status: 201, json: { checkoutUrl: 'https://pagamento.exemplo.test/checkout?pref_id=31' } }),
  )
  await page.route('**/api/custom-orders/31/payments/simulate', () => {
    throw new Error('simulação não deve ser chamada')
  })
  await page.route('https://pagamento.exemplo.test/**', (route) =>
    route.fulfill({ contentType: 'text/html', body: '<h1>Mercado Pago de teste</h1>' }),
  )
  await page.goto('/#custom-order/31')
  await expect(page.getByRole('heading', { name: 'Pagar sinal com Mercado Pago' })).toBeVisible()
  await expect(page.getByText('Valor do sinal:')).toContainText('103,25')
  await expect(page.getByRole('button', { name: 'Simular pagamento do sinal' })).toHaveCount(0)
  await expect.poll(() => syncs.length).toBe(1)
  expect(syncs[0]).toBe('csrf-approval')
  await page.getByRole('button', { name: 'Já paguei, atualizar status' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Ainda não recebemos a aprovação' })).toBeVisible()
  await page.getByRole('button', { name: 'Pagar sinal com Mercado Pago' }).click()
  await expect(page.getByRole('heading', { name: 'Mercado Pago de teste' })).toBeVisible()

  approved = true
  await page.goto('/pagamento/encomenda/31?collection_status=approved&external_reference=encomenda-31-sinal')
  await expect(page).toHaveURL(/\/#custom-order\/31$/)
  await expect(
    page.getByRole('status').filter({ hasText: 'Sinal aprovado pelo Mercado Pago. A produção da sua peça começou.' }),
  ).toBeVisible()
  await expect(page.getByText('Em produção', { exact: true }).first()).toBeVisible()
  await expect(page.getByText('Sinal · Aprovado · Cartão', { exact: true })).toBeVisible()
  await expect(page.getByText(/^Tentativa 1 ·/)).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Pagar sinal com Mercado Pago' })).toHaveCount(0)
})

test('admin registra a próxima etapa com motivo e vê conflito quando a situação mudou', async ({ page }) => {
  await setup(page, 'ADMIN')
  const bodies: object[] = []
  const keys: string[] = []
  const producing = {
    ...order,
    status: 'IN_PRODUCTION',
    customer: quote.customer,
    productionStartedAt: '2026-12-15T14:00:00Z',
    expectedReadyDate: '2026-12-29',
    allowedTransitions: ['AWAITING_BALANCE'],
    payments: [],
    history: [],
  }
  let current: object = producing
  await page.unroute('**/api/**/custom-orders/31')
  await page.route('**/api/admin/custom-orders/31', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/custom-orders/31/transitions', (route) => {
    bodies.push(route.request().postDataJSON())
    keys.push(route.request().headers()['idempotency-key'])
    if (bodies.length === 1)
      return route.fulfill({
        json: { order: { ...producing, status: 'AWAITING_BALANCE', allowedTransitions: [] }, replayed: false },
      })
    current = { ...producing, status: 'COMPLETED', allowedTransitions: [] }
    return route.fulfill({
      status: 409,
      json: {
        error: 'CUSTOM_ORDER_STATUS_CHANGED',
        message: 'A situação da encomenda mudou. Atualize antes de continuar.',
      },
    })
  })
  await page.goto('/#admin/custom-order/31')
  await expect(page.getByLabel('Próxima etapa')).toHaveValue('AWAITING_BALANCE')
  await page.getByLabel('Motivo da atualização').fill('Peça pronta e conferida')
  await page.getByRole('button', { name: 'Registrar etapa' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Etapa registrada' })).toBeVisible()
  await expect(page.getByText('Aguardando o pagamento simulado do saldo pelo cliente.')).toBeVisible()
  expect(bodies[0]).toEqual({
    expectedStatus: 'IN_PRODUCTION',
    newStatus: 'AWAITING_BALANCE',
    reason: 'Peça pronta e conferida',
  })
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  current = producing
  await page.getByRole('button', { name: 'Atualizar encomenda' }).click()
  await page.getByLabel('Motivo da atualização').fill('Segunda tentativa')
  await page.getByRole('button', { name: 'Registrar etapa' }).click()
  await expect(page.getByText('Concluída', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: 'A situação da encomenda mudou' })).toBeVisible()
  await expect(page.getByText('Esta encomenda não possui avanço operacional disponível.')).toBeVisible()
  expect(keys[1]).not.toBe(keys[0])
})
