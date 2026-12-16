import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'
const customer = { id: 7, name: 'Cliente', email: 'cliente@exemplo.test', role: 'CUSTOMER' }
const body = {
  productType: 'FRAME',
  widthCm: 30,
  heightCm: 40,
  measurementReference: 'INTERNAL',
  desiredFinish: 'Preto fosco',
  requiresPrinting: false,
  notes: 'Levarei a fotografia à loja.',
}
const quote = {
  ...body,
  id: 9,
  status: 'RECEIVED',
  createdAt: '2026-12-15T12:00:00Z',
  requiresManualReview: false,
  customer,
}
async function setup(page: Page, role = 'CUSTOMER') {
  await page.route('**/api/**/proposals?*', (route) =>
    route.fulfill({
      json: {
        quoteId: 9,
        quoteStatus: 'RECEIVED',
        latestRevision: 0,
        items: [],
        page: 1,
        pageSize: 10,
        hasNext: false,
        validityDays: 7,
        depositPercentage: 50,
      },
    }),
  )
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { user: { ...customer, role }, csrfToken: 'csrf-quote' } }),
  )
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/quotes/9', (route) => route.fulfill({ json: quote }))
}
async function fill(page: Page) {
  await page.getByLabel('Largura (cm)').fill('30')
  await page.getByLabel('Altura (cm)').fill('40')
  await page.getByLabel('Acabamento desejado').fill(body.desiredFinish)
  await page.getByLabel('Observações da peça').fill(body.notes)
}
test('visitante precisa entrar e cliente não acessa fila administrativa', async ({ page }) => {
  await setup(page)
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.goto('/#personalize')
  await expect(page.getByRole('link', { name: 'Entrar na conta', exact: true })).toBeVisible()
  await expect(page.getByLabel('Largura (cm)')).toHaveCount(0)
  await setup(page)
  let calls = 0
  await page.route('**/api/admin/quotes**', (route) => {
    calls++
    return route.fulfill({ status: 403 })
  })
  await page.goto('/#admin/quotes')
  await expect(page.getByRole('alert')).toContainText('Acesso restrito')
  expect(calls).toBe(0)
})
test('envio normalizado com CSRF, confirmação única e detalhe persistido', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/quotes', async (route) => {
    calls++
    expect(route.request().postDataJSON()).toEqual(body)
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-quote')
    expect(route.request().headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    await new Promise((resolve) => setTimeout(resolve, 200))
    return route.fulfill({ status: 201, json: { quote, replayed: false } })
  })
  await page.goto('/#personalize')
  await fill(page)
  await page.getByRole('button', { name: 'Solicitar orçamento', exact: true }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page.getByRole('heading', { name: 'Orçamento #9', exact: true })).toBeVisible()
  await expect(page.getByRole('region', { name: 'Especificações da solicitação' })).toContainText(body.notes)
  expect(calls).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.quote.pending.7'))).toBeNull()
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
test('espelho bloqueia impressão e medidas especiais indicam análise manual', async ({ page }) => {
  await setup(page)
  await page.goto('/#personalize')
  await fill(page)
  await page.getByLabel('Incluir impressão da arte', { exact: false }).check()
  await page.getByLabel('Tipo de peça').selectOption('MIRROR')
  await expect(page.getByRole('checkbox')).not.toBeChecked()
  await expect(page.getByRole('checkbox')).toBeDisabled()
  await page.getByLabel('Largura (cm)').fill('120')
  await expect(page.getByRole('status').filter({ hasText: 'análise de viabilidade' })).toBeVisible()
})
test('resposta perdida recupera a solicitação sem repetir criação', async ({ page }) => {
  await setup(page)
  let posts = 0
  await page.route('**/api/quotes', (route) => {
    posts++
    return route.abort()
  })
  await page.route('**/api/quotes/by-key/*', (route) => route.fulfill({ json: quote }))
  await page.goto('/#personalize')
  await fill(page)
  await page.getByRole('button', { name: 'Solicitar orçamento', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Orçamento #9', exact: true })).toBeVisible()
  expect(posts).toBe(1)
})
test('recarga mantém corpo pendente e reenvia apenas a mesma confirmação', async ({ page }) => {
  await setup(page)
  const pending = { key: '11111111-1111-4111-8111-111111111111', request: body }
  await page.addInitScript((value) => sessionStorage.setItem('casa.quote.pending.7', JSON.stringify(value)), pending)
  await page.route('**/api/quotes/by-key/*', (route) =>
    route.fulfill({ status: 404, json: { error: 'QUOTE_NOT_FOUND', message: 'Não encontrada.' } }),
  )
  await page.route('**/api/quotes', (route) => {
    expect(route.request().postDataJSON()).toEqual(body)
    expect(route.request().headers()['idempotency-key']).toBe(pending.key)
    return route.fulfill({ status: 201, json: { quote, replayed: false } })
  })
  await page.goto('/#personalize')
  await expect(page.getByText('Envio pendente de confirmação', { exact: true })).toBeVisible()
  await expect(page.getByLabel('Largura (cm)')).toHaveCount(0)
  await page.getByRole('button', { name: 'Recuperar ou confirmar envio' }).click()
  await expect(page.getByRole('heading', { name: 'Orçamento #9', exact: true })).toBeVisible()
})
test('cliente filtra e pagina solicitações e não recebe detalhe de terceiro', async ({ page }) => {
  await setup(page)
  const queries: URL[] = []
  await page.route('**/api/quotes?*', (route) => {
    const query = new URL(route.request().url())
    queries.push(query)
    return route.fulfill({
      json: {
        items: [quote],
        page: Number(query.searchParams.get('page')),
        pageSize: 20,
        hasNext: !query.searchParams.has('status'),
      },
    })
  })
  await page.goto('/#quotes')
  await expect(page.getByRole('heading', { name: 'Orçamento #9', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Próxima →' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('page')).toBe('2')
  await page.getByLabel('Situação do orçamento').selectOption('RECEIVED')
  await page.getByRole('button', { name: 'Filtrar orçamentos' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('status')).toBe('RECEIVED')
  expect(queries.at(-1)?.searchParams.get('page')).toBe('1')
  await page.route('**/api/quotes/99', (route) =>
    route.fulfill({
      status: 404,
      json: { error: 'QUOTE_NOT_FOUND', message: 'Solicitação de orçamento não encontrada.' },
    }),
  )
  await page.goto('/#quote/99')
  await expect(page.getByRole('alert')).toContainText('não encontrada')
  await expect(page.getByRole('region', { name: 'Especificações da solicitação' })).toHaveCount(0)
})
test('admin consulta fila e especificações com identificação do cliente', async ({ page }) => {
  await setup(page, 'ADMIN')
  await page.route('**/api/admin/quotes?*', (route) =>
    route.fulfill({ json: { items: [quote], page: 1, pageSize: 20, hasNext: false } }),
  )
  await page.route('**/api/admin/quotes/9', (route) => route.fulfill({ json: quote }))
  await page.goto('/#admin/quotes')
  await expect(page.getByText(customer.email, { exact: false })).toBeVisible()
  await page
    .getByRole('link')
    .filter({ has: page.getByRole('heading', { name: 'Orçamento #9', exact: true }) })
    .click()
  await expect(page.getByRole('region', { name: 'Especificações da solicitação' })).toContainText(customer.email)
})
