import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 7, name: 'Operador da Loja', email: 'operador@exemplo.test', role: 'ADMIN' }
const alert = {
  id: 4,
  kind: 'ORDER_CLOSED',
  providerPaymentId: '195700000001',
  orderId: 12,
  amount: 89.9,
  detail:
    'Pagamento 195700000001 do Mercado Pago foi aprovado, mas o pedido #12 está CANCELLED. Estorne pelo painel do Mercado Pago.',
  createdAt: '2026-12-17T10:00:00Z',
}

async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { user: { ...admin, role }, csrfToken: 'csrf-admin' } }),
  )
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/admin/orders?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 20, hasNext: false } }),
  )
}

test('painel avisa pagamentos com problema e a loja registra a solução', async ({ page }) => {
  await setup(page)
  let resolved = false
  let body: unknown
  const done = {
    ...alert,
    resolvedAt: '2026-12-17T11:00:00Z',
    resolvedBy: 'Operador da Loja',
    resolution: 'Estornado pelo painel.',
  }
  await page.route('**/api/admin/payment-alerts?*', (route) => {
    const status = new URL(route.request().url()).searchParams.get('status')
    if (status === 'RESOLVED') return route.fulfill({ json: resolved ? [done] : [] })
    return route.fulfill({ json: resolved ? [] : [alert] })
  })
  await page.route('**/api/admin/payment-alerts/4/resolve', (route) => {
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-admin')
    body = route.request().postDataJSON()
    resolved = true
    return route.fulfill({ json: done })
  })
  await page.goto('/#admin/orders')
  await expect(page.getByRole('status').filter({ hasText: '1 pagamento precisa de atenção.' })).toBeVisible()
  await page.getByRole('link', { name: 'Ver alertas de pagamento →' }).click()
  await expect(page.getByRole('heading', { name: 'Alertas de pagamento' })).toBeVisible()
  await expect(page.getByText('Pago depois do cancelamento')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Abrir pedido #12 →' })).toHaveAttribute('href', '#admin/order/12')
  await page.getByRole('button', { name: 'Marcar como resolvido' }).click()
  await expect(page.getByRole('alert')).toContainText('1 a 500 caracteres')
  expect(resolved).toBe(false)
  await page.getByLabel('O que foi feito').fill('  Estornado pelo painel.  ')
  await page.getByRole('button', { name: 'Marcar como resolvido' }).click()
  await expect(page.getByText('Nenhum pagamento precisa de atenção.')).toBeVisible()
  expect(body).toEqual({ resolution: 'Estornado pelo painel.' })
  await page.getByRole('button', { name: 'Resolvidos' }).click()
  await expect(page.getByText(/Resolvido em .* por Operador da Loja: Estornado pelo painel\./)).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('sem alertas pendentes o painel de pedidos não mostra aviso', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/payment-alerts?*', (route) => route.fulfill({ json: [] }))
  await page.goto('/#admin/orders')
  await expect(page.getByRole('heading', { name: 'Pedidos da loja' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Alertas de pagamento →' })).toBeVisible()
  await expect(page.getByText('precisa de atenção')).toHaveCount(0)
})

test('cliente não vê a página de alertas nem consulta a API', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  let requests = 0
  await page.route('**/api/admin/payment-alerts**', (route) => {
    requests++
    return route.fulfill({ status: 403, json: {} })
  })
  await page.goto('/#admin/payment-alerts')
  await expect(page.getByText('Acesso restrito à administração.')).toBeVisible()
  expect(requests).toBe(0)
})
