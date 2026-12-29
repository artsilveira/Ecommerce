import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 1, name: 'Loja', email: 'loja@exemplo.test', role: 'ADMIN', emailVerified: true }
const password = 'Uma frase longa para teste!'
const session = { user: admin, csrfToken: 'csrf-admin' }

async function mockCatalog(page: Page) {
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
}

test('login com verificação em duas etapas pede o código antes de entrar', async ({ page }) => {
  await mockCatalog(page)
  let authenticated = false
  const codes: unknown[] = []
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ status: authenticated ? 200 : 401, json: authenticated ? session : { error: 'UNAUTHORIZED' } }),
  )
  await page.route('**/api/auth/two-factor', (route) => route.fulfill({ json: { enabled: true } }))
  await page.route('**/api/auth/login', (route) =>
    route.fulfill({ json: { twoFactorRequired: true, challenge: 'desafio' } }),
  )
  await page.route('**/api/auth/login/verify', async (route) => {
    const body = route.request().postDataJSON()
    codes.push(body)
    if (body.code === '111111')
      return route.fulfill({
        status: 401,
        json: {
          error: 'INVALID_TWO_FACTOR_CODE',
          message: 'Código incorreto ou já usado. Confira o aplicativo e digite o código que aparece agora.',
        },
      })
    authenticated = true
    return route.fulfill({ json: session })
  })
  await page.goto('/#login')
  await page.getByLabel('Email', { exact: true }).fill(admin.email)
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Código de verificação' })).toBeVisible()
  const field = page.getByLabel('Código de 6 números')
  await field.fill('111 111')
  await expect(field).toHaveValue('111111')
  await page.getByRole('button', { name: 'Confirmar código' }).click()
  await expect(page.getByRole('alert')).toContainText('Código incorreto')
  await expect(field).toHaveValue('')
  await field.fill('246810')
  await page.getByRole('button', { name: 'Confirmar código' }).click()
  await expect(page).toHaveURL(/#admin\/orders$/)
  expect(codes).toEqual([
    { challenge: 'desafio', code: '111111' },
    { challenge: 'desafio', code: '246810' },
  ])
  await page.goto('/#account')
  await expect(page.getByText('Ligada. Para entrar no painel')).toBeVisible()
})

test('código expirado volta para email e senha', async ({ page }) => {
  await mockCatalog(page)
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: { error: 'UNAUTHORIZED' } }))
  await page.route('**/api/auth/login', (route) =>
    route.fulfill({ json: { twoFactorRequired: true, challenge: 'desafio' } }),
  )
  await page.route('**/api/auth/login/verify', (route) =>
    route.fulfill({
      status: 401,
      json: {
        error: 'TWO_FACTOR_EXPIRED',
        message: 'O tempo para digitar o código acabou. Entre com email e senha de novo.',
      },
    }),
  )
  await page.goto('/#login')
  await page.getByLabel('Email', { exact: true }).fill(admin.email)
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await page.getByLabel('Código de 6 números').fill('123456')
  await page.getByRole('button', { name: 'Confirmar código' }).click()
  await expect(page.getByRole('alert')).toContainText('O tempo para digitar o código acabou')
  await expect(page.getByLabel('Senha', { exact: true })).toBeVisible()
})

test('admin liga a verificação lendo o código QR e confirmando o código', async ({ page }) => {
  await mockCatalog(page)
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: session }))
  let enabled = false
  await page.route('**/api/auth/two-factor', (route) => route.fulfill({ json: { enabled } }))
  await page.route('**/api/auth/two-factor/setup', (route) => {
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    return route.fulfill({
      json: {
        secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ',
        uri: 'otpauth://totp/Casa%20das%20Molduras%3Aloja%40exemplo.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ',
      },
    })
  })
  await page.route('**/api/auth/two-factor/enable', (route) => {
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    expect(route.request().postDataJSON()).toEqual({ code: '287082' })
    enabled = true
    return route.fulfill({ json: { enabled: true } })
  })
  await page.goto('/#account')
  await expect(page.getByText('Desligada. Com ela ligada')).toBeVisible()
  await page.getByRole('button', { name: 'Ligar verificação em duas etapas' }).click()
  const qr = page.getByRole('img', { name: 'Código QR para o aplicativo autenticador' })
  await expect(qr).toBeVisible()
  expect(await qr.getAttribute('src')).toMatch(/^data:image\/png;base64,/)
  await expect(page.getByText('GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ')).toBeVisible()
  await page.getByLabel('Código de 6 números').fill('287082')
  await page.getByRole('button', { name: 'Confirmar e ligar' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'A partir de agora' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Desligar a verificação em duas etapas' })).toBeVisible()
})

test('cliente não vê a verificação em duas etapas', async ({ page }) => {
  await mockCatalog(page)
  let asked = false
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { ...session, user: { ...admin, role: 'CUSTOMER' } } }),
  )
  await page.route('**/api/auth/two-factor', (route) => {
    asked = true
    return route.fulfill({ status: 403, json: { error: 'FORBIDDEN' } })
  })
  await page.goto('/#account')
  await expect(page.getByRole('heading', { name: 'Minha conta' })).toBeVisible()
  await expect(page.getByText('Verificação em duas etapas')).toHaveCount(0)
  expect(asked).toBe(false)
})
