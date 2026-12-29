import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'
const user = { id: 7, name: 'Operador', email: 'operador@exemplo.test', role: 'ADMIN' }
const quote = {
  id: 9,
  productType: 'FRAME',
  widthCm: 30,
  heightCm: 40,
  measurementReference: 'INTERNAL',
  desiredFinish: 'Preto',
  requiresPrinting: false,
  notes: 'Arte física.',
  status: 'RECEIVED',
  createdAt: '2026-12-15T12:00:00Z',
  requiresManualReview: false,
  customer: { id: 1, name: 'Cliente', email: 'cliente@exemplo.test' },
}
const proposal = {
  id: 11,
  revisionNumber: 1,
  createdBy: 7,
  actorName: 'Operador',
  specifications: 'Moldura preta com vidro.',
  components: [
    { description: 'Moldura', amount: 35 },
    { description: 'Montagem', amount: 25 },
  ],
  productionPrice: 60,
  productionDays: 5,
  depositPercentage: 50,
  createdAt: '2026-12-15T12:00:00Z',
  validUntil: '2026-12-22T12:00:00Z',
  expired: false,
}
const request = {
  expectedRevision: 0,
  specifications: 'Moldura preta com vidro.',
  components: [
    { description: 'Moldura', amount: '35.00' },
    { description: 'Montagem', amount: '25.00' },
  ],
  productionDays: 5,
}
const empty = {
  quoteId: 9,
  quoteStatus: 'RECEIVED',
  latestRevision: 0,
  items: [],
  page: 1,
  pageSize: 10,
  hasNext: false,
  validityDays: 7,
  depositPercentage: 50,
}
async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { user: { ...user, role }, csrfToken: 'csrf-proposal' } }),
  )
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/**/quotes/9', (route) => route.fulfill({ json: quote }))
  await page.route('**/api/quotes/9', (route) => route.fulfill({ json: quote }))
}
async function fill(page: Page) {
  await page.getByLabel('O que será feito (o cliente vê este texto)').fill(request.specifications)
  await page.getByLabel('Item 1 (ex.: moldura, vidro, impressão)', { exact: true }).fill('Moldura')
  await page.getByLabel('Valor do item 1 (R$)', { exact: true }).fill('35,00')
  await page.getByRole('button', { name: 'Adicionar outro item' }).click()
  await page.getByLabel('Item 2 (ex.: moldura, vidro, impressão)', { exact: true }).fill('Montagem')
  await page.getByLabel('Valor do item 2 (R$)', { exact: true }).fill('25.00')
}
test('admin publica com custos, versão e CSRF e bloqueia envio duplo', async ({ page }) => {
  await setup(page)
  let published = false
  let calls = 0
  await page.route('**/api/admin/quotes/9/proposals?*', (route) =>
    route.fulfill({
      json: published ? { ...empty, quoteStatus: 'RESPONDED', latestRevision: 1, items: [proposal] } : empty,
    }),
  )
  await page.route('**/api/admin/quotes/9/proposals', async (route) => {
    calls++
    expect(route.request().postDataJSON()).toEqual(request)
    expect(route.request().headers()['x-csrf-token']).toBe('csrf-proposal')
    await new Promise((resolve) => setTimeout(resolve, 200))
    published = true
    return route.fulfill({ status: 201, json: { proposal, replayed: false } })
  })
  await page.goto('/#admin/quote/9')
  await fill(page)
  await expect(page.getByRole('status').filter({ hasText: 'Preço da encomenda' })).toContainText('60,00')
  await page.getByRole('button', { name: 'Publicar proposta', exact: true }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page.getByRole('status').filter({ hasText: 'Proposta publicada' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Proposta · Versão 1', exact: true })).toBeVisible()
  expect(calls).toBe(1)
  expect(await page.evaluate(() => sessionStorage.getItem('casa.proposal.pending.7.9'))).toBeNull()
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
test('cliente vê composição, versões, validade e prazo sem publicação', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  await page.route('**/api/quotes/9/proposals?*', (route) =>
    route.fulfill({
      json: {
        ...empty,
        quoteStatus: 'RESPONDED',
        latestRevision: 2,
        items: [{ ...proposal, id: 12, revisionNumber: 2, expired: true }, proposal],
      },
    }),
  )
  await page.goto('/#quote/9')
  await expect(page.getByText('Validade encerrada', { exact: true })).toBeVisible()
  await expect(page.getByText('Versão anterior', { exact: true })).toBeVisible()
  await expect(page.getByText('Moldura preta com vidro.', { exact: true })).toHaveCount(2)
  await expect(page.getByRole('button', { name: 'Publicar proposta', exact: true })).toHaveCount(0)
  await expect(page.getByText('Válida até', { exact: false }).first()).toBeVisible()
})
test('confirmação perdida fica imutável e reenvia a mesma versão', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/quotes/9/proposals?*', (route) => route.fulfill({ json: empty }))
  let calls = 0
  const bodies: unknown[] = []
  await page.route('**/api/admin/quotes/9/proposals', (route) => {
    calls++
    bodies.push(route.request().postDataJSON())
    return calls === 1 ? route.abort() : route.fulfill({ json: { proposal, replayed: true } })
  })
  await page.goto('/#admin/quote/9')
  await fill(page)
  await page.getByRole('button', { name: 'Publicar proposta', exact: true }).click()
  await expect(page.getByText('Publicação pendente de confirmação', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Recuperar publicação' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Proposta recuperada' })).toBeVisible()
  expect(bodies).toEqual([request, request])
})
test('recarga recupera publicação mesmo quando uma versão já aparece no servidor', async ({ page }) => {
  await setup(page)
  await page.addInitScript((body) => sessionStorage.setItem('casa.proposal.pending.7.9', JSON.stringify(body)), request)
  await page.route('**/api/admin/quotes/9/proposals?*', (route) =>
    route.fulfill({ json: { ...empty, quoteStatus: 'RESPONDED', latestRevision: 1, items: [proposal] } }),
  )
  await page.route('**/api/admin/quotes/9/proposals', (route) => {
    expect(route.request().postDataJSON()).toEqual(request)
    return route.fulfill({ json: { proposal, replayed: true } })
  })
  await page.goto('/#admin/quote/9')
  await expect(page.getByText('Publicação pendente de confirmação', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Recuperar publicação' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Proposta recuperada' })).toBeVisible()
})
test('conflito atualiza versão e exige nova elaboração', async ({ page }) => {
  await setup(page)
  let changed = false
  await page.route('**/api/admin/quotes/9/proposals?*', (route) =>
    route.fulfill({
      json: changed ? { ...empty, quoteStatus: 'RESPONDED', latestRevision: 1, items: [proposal] } : empty,
    }),
  )
  await page.route('**/api/admin/quotes/9/proposals', (route) => {
    changed = true
    return route.fulfill({
      status: 409,
      json: { error: 'PROPOSAL_REVISION_CHANGED', message: 'Uma proposta já ocupa esta versão.' },
    })
  })
  await page.goto('/#admin/quote/9')
  await fill(page)
  await page.getByRole('button', { name: 'Publicar proposta', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('já ocupa')
  await page.getByRole('button', { name: 'Mudar a proposta' }).click()
  await expect(page.getByText('Esta será a proposta nº 2.', { exact: false })).toBeVisible()
  await expect(page.getByLabel('O que será feito (o cliente vê este texto)')).toHaveValue('')
})
test('pedido de orçamento encerrado não permite nova publicação', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/quotes/9/proposals?*', (route) =>
    route.fulfill({ json: { ...empty, quoteStatus: 'APPROVED', latestRevision: 1, items: [proposal] } }),
  )
  await page.goto('/#admin/quote/9')
  await expect(page.getByRole('heading', { name: 'Proposta · Versão 1', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Publicar proposta', exact: true })).toHaveCount(0)
})
