import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 7, name: 'Operador', email: 'operador@exemplo.test', role: 'ADMIN' }
const session = { user: admin, csrfToken: 'csrf-inventory' }
const item = {
  variantId: 11,
  productId: 1,
  productName: 'Moldura Essencial',
  sku: 'ESSENTIAL-BLACK',
  finish: 'Preto fosco',
  price: 59.9,
  productActive: true,
  variantActive: true,
  categoryActive: true,
  stockQuantity: 5,
  reservedQuantity: 3,
  availableQuantity: 2,
  lowStock: true,
}
const detail = {
  item,
  history: [
    {
      id: 1,
      movementType: 'INITIAL_STOCK',
      stockDelta: 5,
      reservedDelta: 0,
      reason: 'Abertura do estoque.',
      createdAt: '2026-12-15T12:00:00Z',
    },
  ],
  hasMoreHistory: false,
}
async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/admin/inventory/11', (route) => route.fulfill({ json: detail }))
}
test('cliente não acessa dados de estoque pela rota direta', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  let requests = 0
  await page.route('**/api/admin/inventory**', (route) => {
    requests++
    return route.fulfill({ status: 403 })
  })
  await page.goto('/#admin/inventory')
  await expect(page.getByRole('alert')).toContainText('Acesso restrito')
  expect(requests).toBe(0)
})
test('busca e estoque baixo combinam filtros e reiniciam paginação', async ({ page }) => {
  await setup(page)
  const queries: URL[] = []
  await page.route('**/api/admin/inventory?*', (route) => {
    const query = new URL(route.request().url())
    queries.push(query)
    return route.fulfill({
      json: {
        items: [item],
        page: Number(query.searchParams.get('page')),
        pageSize: 20,
        hasNext: !query.searchParams.has('q'),
      },
    })
  })
  await page.goto('/#admin/inventory')
  await expect(page.getByRole('heading', { name: item.productName })).toBeVisible()
  await expect(page.getByText('Estoque baixo', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Próxima →' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('page')).toBe('2')
  await page.getByLabel('Buscar produto, cor ou código').fill('ESSENTIAL')
  await page.getByLabel('Somente estoque baixo').check()
  await page.getByRole('button', { name: 'Filtrar estoque' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('q')).toBe('ESSENTIAL')
  expect(queries.at(-1)?.searchParams.get('lowStock')).toBe('true')
  expect(queries.at(-1)?.searchParams.get('page')).toBe('1')
  await expect(page.getByRole('button', { name: 'Próxima →' })).toBeDisabled()
})
test('saída assina quantidade e inclui CSRF e chave sem permitir clique duplo', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/admin/inventory/11/adjustments', async (route) => {
    calls++
    expect(route.request().postDataJSON()).toEqual({ stockDelta: -2, reason: 'Perda na conferência.' })
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    await new Promise((resolve) => setTimeout(resolve, 200))
    return route.fulfill({
      status: 201,
      json: { detail: { ...detail, item: { ...item, stockQuantity: 3, availableQuantity: 0 } }, replayed: false },
    })
  })
  await page.goto('/#admin/inventory/11')
  await page.getByLabel('Tipo de ajuste').selectOption('OUT')
  await page.getByLabel('Quantidade de unidades').fill('2')
  await page.getByLabel('Motivo do ajuste').fill('Perda na conferência.')
  await page.getByRole('button', { name: 'Confirmar ajuste', exact: true }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page.getByRole('status').filter({ hasText: 'Ajuste registrado' })).toBeVisible()
  expect(calls).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.inventory.adjustment.7.11'))).toBeNull()
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
test('resposta perdida recupera movimentação sem repetir POST', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/admin/inventory/11/adjustments', (route) => {
    calls++
    return route.abort()
  })
  await page.route('**/api/admin/inventory/11/adjustments/by-key/*', (route) =>
    route.fulfill({ json: { detail, replayed: true } }),
  )
  await page.goto('/#admin/inventory/11')
  await page.getByLabel('Motivo do ajuste').fill('Conferência.')
  await page.getByRole('button', { name: 'Confirmar ajuste', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Ajuste recuperado' })).toBeVisible()
  expect(calls).toBe(1)
})
test('reabertura preserva conteúdo pendente e consulta resultado antes de reenviar', async ({ page }) => {
  await setup(page)
  const pending = { key: '11111111-1111-4111-8111-111111111111', stockDelta: -1, reason: 'Avaria identificada.' }
  await page.addInitScript(
    (value) => sessionStorage.setItem('casa.inventory.adjustment.7.11', JSON.stringify(value)),
    pending,
  )
  let calls = 0
  await page.route('**/api/admin/inventory/11/adjustments', (route) => {
    calls++
    return route.fulfill({ json: {} })
  })
  await page.route('**/api/admin/inventory/11/adjustments/by-key/*', (route) =>
    route.fulfill({ json: { detail, replayed: true } }),
  )
  await page.goto('/#admin/inventory/11')
  await expect(page.getByText('Confirmação pendente', { exact: true })).toBeVisible()
  await expect(page.getByLabel('Motivo do ajuste')).toHaveCount(0)
  await page.getByRole('button', { name: 'Recuperar ou confirmar ajuste' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Ajuste recuperado' })).toBeVisible()
  expect(calls).toBe(0)
})
test('reserva impede saída e atualiza quantidades antes de nova confirmação', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/inventory/11/adjustments', (route) =>
    route.fulfill({
      status: 409,
      json: { error: 'STOCK_RESERVED', message: 'Unidades reservadas não podem ser removidas.' },
    }),
  )
  await page.goto('/#admin/inventory/11')
  await page.getByLabel('Tipo de ajuste').selectOption('OUT')
  await page.getByLabel('Quantidade de unidades').fill('3')
  await page.getByLabel('Motivo do ajuste').fill('Conferência.')
  await page.getByRole('button', { name: 'Confirmar ajuste', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('Unidades reservadas')
  await expect(page.getByRole('button', { name: 'Confirmar ajuste', exact: true })).toBeVisible()
  expect(await page.evaluate(() => sessionStorage.getItem('casa.inventory.adjustment.7.11'))).toBeNull()
})
test('revogação de perfil remove quantidades e histórico da tela', async ({ page }) => {
  await setup(page)
  let role = 'ADMIN'
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/admin/inventory/11/adjustments', (route) => {
    role = 'CUSTOMER'
    return route.fulfill({ status: 403, json: { error: 'ADMIN_REQUIRED', message: 'Acesso restrito.' } })
  })
  await page.goto('/#admin/inventory/11')
  await page.getByLabel('Motivo do ajuste').fill('Conferência.')
  await page.getByRole('button', { name: 'Confirmar ajuste', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('Acesso restrito à administração')
  await expect(page.getByRole('region', { name: 'Histórico de estoque' })).toHaveCount(0)
})
