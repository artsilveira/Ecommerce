import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 7, name: 'Operador da Loja', email: 'operador@exemplo.test', role: 'ADMIN' }
const session = { user: admin, csrfToken: 'csrf-admin' }
const customer = { id: 1, name: 'Cliente do Pedido', email: 'cliente@exemplo.test' }
const order = {
  id: 9,
  status: 'CONFIRMED',
  fulfillmentMethod: 'PICKUP',
  recipientName: customer.name,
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
function allowed(status: string, method = 'PICKUP') {
  return status === 'CONFIRMED'
    ? ['PREPARING']
    : status === 'PREPARING'
      ? [method === 'PICKUP' ? 'READY_FOR_PICKUP' : 'READY_FOR_DELIVERY']
      : status === 'READY_FOR_DELIVERY'
        ? ['OUT_FOR_DELIVERY']
        : ['OUT_FOR_DELIVERY', 'READY_FOR_PICKUP'].includes(status)
          ? ['COMPLETED']
          : []
}
function detail(status = 'CONFIRMED', method = 'PICKUP') {
  return {
    order: { ...order, status, fulfillmentMethod: method },
    customer,
    history: [
      {
        id: 1,
        performedBy: 1,
        actorName: customer.name,
        previousStatus: 'PENDING_PAYMENT',
        newStatus: 'CONFIRMED',
        reason: 'Pagamento simulado aprovado.',
        createdAt: order.createdAt,
      },
    ],
    allowedTransitions: allowed(status, method),
  }
}
async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
}

test('cliente não vê administração e não consulta API administrativa pela rota direta', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  let requests = 0
  await page.route('**/api/admin/**', (route) => {
    requests++
    return route.fulfill({ status: 403 })
  })
  await page.goto('/#admin/orders')
  await expect(page.getByRole('alert')).toContainText('Acesso restrito')
  await expect(page.getByRole('link', { name: 'Administração', exact: true })).toHaveCount(0)
  expect(requests).toBe(0)
})

test('visitante precisa de sessão antes de acessar o painel', async ({ page }) => {
  await setup(page)
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.goto('/#admin/orders')
  await expect(page.getByRole('link', { name: 'Entrar na conta', exact: true })).toBeVisible()
})

test('administrador filtra por situação e recebimento e pagina resultados', async ({ page }) => {
  await setup(page)
  const queries: URL[] = []
  await page.route('**/api/admin/orders?*', (route) => {
    const query = new URL(route.request().url())
    queries.push(query)
    const pageNumber = Number(query.searchParams.get('page'))
    return route.fulfill({
      json: {
        items: [{ ...order, id: pageNumber === 1 ? 9 : 8, customerName: customer.name, customerEmail: customer.email }],
        page: pageNumber,
        pageSize: 20,
        hasNext: pageNumber === 1,
      },
    })
  })
  await page.goto('/#admin/orders')
  await expect(page.getByRole('heading', { name: 'Pedido #9', exact: true })).toBeVisible()
  await page.getByLabel('Situação do pedido', { exact: true }).selectOption('CONFIRMED')
  await page.getByLabel('Recebimento', { exact: true }).selectOption('PICKUP')
  await page.getByRole('button', { name: 'Filtrar pedidos' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('fulfillmentMethod')).toBe('PICKUP')
  expect(queries.at(-1)?.searchParams.get('status')).toBe('CONFIRMED')
  await page.getByRole('button', { name: 'Próxima →' }).click()
  await expect(page.getByRole('heading', { name: 'Pedido #8', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Próxima →' })).toBeDisabled()
  await page.getByRole('button', { name: 'Limpar filtros' }).click()
  await expect(page.getByRole('heading', { name: 'Pedido #9', exact: true })).toBeVisible()
  expect(queries.at(-1)?.searchParams.has('status')).toBe(false)
})

test('fluxo de retirada registra preparação, liberação e conclusão com histórico', async ({ page }, testInfo) => {
  await setup(page)
  let current = detail()
  const requests: object[] = []
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/orders/9/transitions', async (route) => {
    const body = route.request().postDataJSON()
    requests.push(body)
    expect(body.expectedStatus).toBe(current.order.status)
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    current = {
      ...detail(body.newStatus),
      history: [
        ...current.history,
        {
          id: current.history.length + 1,
          performedBy: admin.id,
          actorName: admin.name,
          previousStatus: body.expectedStatus,
          newStatus: body.newStatus,
          reason: body.reason,
          createdAt: new Date().toISOString(),
        },
      ],
    }
    await route.fulfill({ status: 201, json: { detail: current, replayed: false } })
  })
  await page.goto('/#admin/order/9')
  for (const status of ['PREPARING', 'READY_FOR_PICKUP', 'COMPLETED']) {
    await expect(page.getByLabel('Próxima etapa', { exact: true })).toHaveValue(status)
    await page.getByLabel('Observação (opcional)', { exact: true }).fill(`Etapa operacional ${status}.`)
    await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
    await expect(page.getByRole('status').filter({ hasText: 'Etapa registrada' })).toBeVisible()
  }
  await expect(page.getByRole('status').filter({ hasText: /^Concluído$/ })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Salvar etapa', exact: true })).toHaveCount(0)
  await expect(
    page
      .getByRole('region', { name: 'Histórico de alterações' })
      .getByText('Etapa operacional COMPLETED.', { exact: true }),
  ).toBeVisible()
  expect(requests).toHaveLength(3)
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: testInfo.outputPath('admin-order-mobile.png'), fullPage: true })
})

test('entrega exige saída para entrega antes da conclusão', async ({ page }) => {
  await setup(page)
  let current = detail('READY_FOR_DELIVERY', 'DELIVERY')
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/orders/9/transitions', async (route) => {
    const body = route.request().postDataJSON()
    current = detail(body.newStatus, 'DELIVERY')
    await route.fulfill({ status: 201, json: { detail: current, replayed: false } })
  })
  await page.goto('/#admin/order/9')
  await expect(page.getByLabel('Próxima etapa', { exact: true })).toHaveValue('OUT_FOR_DELIVERY')
  await expect(page.getByLabel('Próxima etapa', { exact: true }).locator('option')).toHaveCount(1)
  await page.getByLabel('Observação (opcional)', { exact: true }).fill('Despachado para entrega local.')
  await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
  await expect(page.getByLabel('Próxima etapa', { exact: true })).toHaveValue('COMPLETED')
})

test('conflito atualiza situação sem avançar automaticamente e limpa a observação', async ({ page }) => {
  await setup(page)
  let current = detail()
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/orders/9/transitions', (route) => {
    current = detail('PREPARING')
    return route.fulfill({
      status: 409,
      json: { error: 'ORDER_STATUS_CHANGED', message: 'Pedido atualizado por outra operação.' },
    })
  })
  await page.goto('/#admin/order/9')
  await page.getByLabel('Observação (opcional)', { exact: true }).fill('Preparação iniciada.')
  await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('outra operação')
  await expect(page.getByRole('status').filter({ hasText: /^Em preparação$/ })).toBeVisible()
  await expect(page.getByLabel('Observação (opcional)', { exact: true })).toHaveValue('')
  await expect(page.getByLabel('Próxima etapa', { exact: true })).toHaveValue('READY_FOR_PICKUP')
})

test('resposta perdida recupera evento pela chave sem repetir atualização', async ({ page }) => {
  await setup(page)
  let requests = 0
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: detail() }))
  await page.route('**/api/admin/orders/9/transitions', (route) => {
    requests++
    return route.abort()
  })
  await page.route('**/api/admin/orders/9/transitions/by-key/*', (route) =>
    route.fulfill({ json: { detail: detail('PREPARING'), replayed: true } }),
  )
  await page.goto('/#admin/order/9')
  await page.getByLabel('Observação (opcional)', { exact: true }).fill('Preparação iniciada.')
  await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Em preparação$/ })).toBeVisible()
  expect(requests).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.admin.transition.7.9'))).toBeNull()
})

test('revogação de perfil remove dados e controles administrativos', async ({ page }) => {
  await setup(page)
  let role = 'ADMIN'
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: detail() }))
  await page.route('**/api/admin/orders/9/transitions', (route) => {
    role = 'CUSTOMER'
    return route.fulfill({ status: 403, json: { error: 'ADMIN_REQUIRED', message: 'Acesso restrito.' } })
  })
  await page.goto('/#admin/order/9')
  await page.getByLabel('Observação (opcional)', { exact: true }).fill('Preparação iniciada.')
  await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('Acesso restrito à administração')
  await expect(page.getByRole('region', { name: 'Histórico de alterações' })).toHaveCount(0)
  await expect(page.getByRole('link', { name: 'Administração', exact: true })).toHaveCount(0)
})

test('etapa sem observação usa o nome da etapa no histórico', async ({ page }) => {
  await setup(page)
  let current = detail('READY_FOR_DELIVERY', 'DELIVERY')
  let reason = ''
  await page.route('**/api/admin/orders/9', (route) => route.fulfill({ json: current }))
  await page.route('**/api/admin/orders/9/transitions', async (route) => {
    const body = route.request().postDataJSON()
    reason = body.reason
    current = detail(body.newStatus, 'DELIVERY')
    await route.fulfill({ status: 201, json: { detail: current, replayed: false } })
  })
  await page.goto('/#admin/order/9')
  await page.getByRole('button', { name: 'Salvar etapa', exact: true }).click()
  await expect(page.getByLabel('Próxima etapa', { exact: true })).toHaveValue('COMPLETED')
  expect(reason).toBe('Em entrega')
})
