import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 7, name: 'Operador', email: 'operador@exemplo.test', role: 'ADMIN' }
const session = { user: admin, csrfToken: 'csrf-counter' }
const black = {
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
  reservedQuantity: 2,
  availableQuantity: 3,
  lowStock: false,
}
const mirror = {
  ...black,
  variantId: 12,
  productName: 'Espelho Redondo',
  sku: 'MIRROR-ROUND',
  finish: 'Dourado',
  price: 120,
  stockQuantity: 4,
  reservedQuantity: 0,
  availableQuantity: 4,
}
const sale = {
  id: 5,
  performedBy: 7,
  performerName: 'Operador',
  customerName: 'Joana',
  paymentMethod: 'PIX',
  total: 239.8,
  createdAt: '2026-12-16T12:00:00Z',
  items: [
    {
      variantId: 11,
      productName: 'Moldura Essencial',
      sku: 'ESSENTIAL-BLACK',
      finish: 'Preto fosco',
      widthCm: 20,
      heightCm: 30,
      measurementReference: 'INTERNAL',
      quantity: 2,
      unitPrice: 59.9,
      lineTotal: 119.8,
      availableNow: 1,
      lowStock: true,
    },
    {
      variantId: 12,
      productName: 'Espelho Redondo',
      sku: 'MIRROR-ROUND',
      finish: 'Dourado',
      widthCm: 40,
      heightCm: 40,
      measurementReference: 'EXTERNAL',
      quantity: 1,
      unitPrice: 120,
      lineTotal: 120,
      availableNow: 3,
      lowStock: false,
    },
  ],
}
async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/admin/inventory?*', (route) =>
    route.fulfill({ json: { items: [black, mirror], page: 1, pageSize: 20, hasNext: false } }),
  )
  await page.route('**/api/admin/counter-sales/5', (route) => route.fulfill({ json: sale }))
}
async function build(page: Page) {
  await page.goto('/#admin/counter-sales/new')
  await page.getByLabel('Buscar produto, cor ou código').fill('moldura')
  await page.getByRole('button', { name: 'Buscar' }).click()
  await page.getByRole('button', { name: 'Adicionar ESSENTIAL-BLACK' }).click()
  await page.getByRole('button', { name: 'Adicionar MIRROR-ROUND' }).click()
  await page.getByLabel('Quantidade de ESSENTIAL-BLACK').fill('2')
  await page.getByLabel('Forma de pagamento').selectOption('PIX')
  await page.getByLabel('Nome do cliente (opcional)').fill('Joana')
}

test('cliente não acessa vendas de balcão', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  let requests = 0
  await page.route('**/api/admin/counter-sales**', (route) => {
    requests++
    return route.fulfill({ status: 403 })
  })
  await page.goto('/#admin/counter-sales/new')
  await expect(page.getByRole('alert')).toContainText('Acesso restrito')
  expect(requests).toBe(0)
})

test('registra a venda uma vez com chave, total esperado e alerta de estoque baixo', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/admin/counter-sales', async (route) => {
    calls++
    expect(route.request().postDataJSON()).toEqual({
      items: [
        { variantId: 11, quantity: 2 },
        { variantId: 12, quantity: 1 },
      ],
      paymentMethod: 'PIX',
      customerName: 'Joana',
      notes: null,
      expectedTotal: 239.8,
    })
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    await new Promise((resolve) => setTimeout(resolve, 200))
    return route.fulfill({ status: 201, json: { sale, replayed: false } })
  })
  await build(page)
  await expect(page.getByText('Total: R$')).toContainText('239,80')
  await page.getByRole('button', { name: 'Confirmar venda' }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page).toHaveURL(/#admin\/counter-sales\/5$/)
  await expect(page.getByText('Estoque baixo após a venda')).toBeVisible()
  await expect(page.getByRole('link', { name: 'ESSENTIAL-BLACK: 1 disponíveis' })).toHaveAttribute(
    'href',
    '#admin/inventory/11',
  )
  expect(calls).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.counter-sale.7'))).toBeNull()
})

test('quantidade acima do disponível é barrada antes de enviar', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/admin/counter-sales', (route) => {
    calls++
    return route.fulfill({ status: 500 })
  })
  await build(page)
  await page.getByLabel('Quantidade de ESSENTIAL-BLACK').fill('3')
  await page.getByLabel('Quantidade de ESSENTIAL-BLACK').fill('4')
  await page.getByRole('button', { name: 'Confirmar venda' }).click()
  await expect(page.getByRole('alert')).toContainText('de 1 até 3 unidades')
  expect(calls).toBe(0)
})

test('resposta perdida recupera a venda pela mesma chave, inclusive após recarregar', async ({ page }) => {
  await setup(page)
  let posts = 0
  const keys: string[] = []
  await page.route('**/api/admin/counter-sales', (route) => {
    posts++
    keys.push(route.request().headers()['idempotency-key'])
    return route.abort()
  })
  await page.route('**/api/admin/counter-sales/by-key/*', (route) => {
    keys.push(route.request().url().split('/').at(-1)!)
    return route.fulfill({
      status: 404,
      json: { error: 'COUNTER_SALE_NOT_FOUND', message: 'Venda de balcão não encontrada.' },
    })
  })
  await build(page)
  await page.getByRole('button', { name: 'Confirmar venda' }).click()
  await expect(page.getByText('Venda pendente de confirmação')).toBeVisible()
  await page.reload()
  await expect(page.getByText('Venda pendente de confirmação')).toBeVisible()
  await page.unroute('**/api/admin/counter-sales/by-key/*')
  await page.unroute('**/api/admin/counter-sales')
  await page.route('**/api/admin/counter-sales', (route) => {
    posts++
    keys.push(route.request().headers()['idempotency-key'])
    return route.fulfill({ status: 200, json: { sale, replayed: true } })
  })
  await page.getByRole('button', { name: 'Recuperar ou confirmar venda' }).click()
  await expect(page).toHaveURL(/#admin\/counter-sales\/5$/)
  expect(posts).toBe(2)
  expect(new Set(keys).size).toBe(1)
})

test('preço alterado descarta a confirmação e atualiza os itens', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/counter-sales', (route) =>
    route.fulfill({
      status: 409,
      json: {
        error: 'COUNTER_SALE_PRICE_CHANGED',
        message: 'Os preços mudaram desde a montagem da venda. Total atual: R$ 249,80. Revise e confirme novamente.',
      },
    }),
  )
  await page.route('**/api/admin/inventory/11', (route) =>
    route.fulfill({ json: { item: { ...black, price: 64.9 }, history: [], hasMoreHistory: false } }),
  )
  await page.route('**/api/admin/inventory/12', (route) =>
    route.fulfill({ json: { item: mirror, history: [], hasMoreHistory: false } }),
  )
  await build(page)
  await page.getByRole('button', { name: 'Confirmar venda' }).click()
  await expect(page.getByRole('alert')).toContainText('Os preços mudaram')
  await expect(page.getByText('Total: R$')).toContainText('249,80')
  expect(await page.evaluate(() => sessionStorage.getItem('casa.counter-sale.7'))).toBeNull()
})
