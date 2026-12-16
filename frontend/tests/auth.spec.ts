import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const user = { id: 42, name: 'Cliente da Interface', email: 'interface@exemplo.test', role: 'CUSTOMER' }
const password = 'Uma frase longa para teste!'
const session = { user, csrfToken: 'csrf-apenas-em-memoria' }

async function mockCatalog(page: Page) {
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
}
async function fillLogin(page: Page, value = password) {
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill(value)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
}

test.beforeEach(async ({ page }) => {
  await mockCatalog(page)
})

test('cadastro, login, restauração da sessão e logout com CSRF', async ({ page }) => {
  let authenticated = false
  let logoutCount = 0
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ status: authenticated ? 200 : 401, json: authenticated ? session : { error: 'UNAUTHORIZED' } }),
  )
  await page.route('**/api/auth/register', async (route) => {
    expect(route.request().postDataJSON()).toEqual({ name: user.name, email: user.email, password })
    await route.fulfill({ status: 201, json: user })
  })
  await page.route('**/api/auth/login', async (route) => {
    expect(route.request().postDataJSON()).toEqual({ email: user.email, password })
    authenticated = true
    await route.fulfill({ json: session })
  })
  await page.route('**/api/auth/logout', async (route) => {
    expect(route.request().method()).toBe('POST')
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    authenticated = false
    logoutCount++
    await route.fulfill({ status: 204 })
  })
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill(user.name)
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByLabel('Confirmar senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Conta criada com sucesso' })).toBeVisible()
  await expect(page.getByLabel('Senha', { exact: true })).toHaveValue('')
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await expect(page.getByText(user.name, { exact: true })).toBeVisible()
  await page.reload()
  await expect(page.getByText(user.email, { exact: true })).toBeVisible()
  expect(await page.evaluate(() => ({ local: { ...localStorage }, session: { ...sessionStorage } }))).toEqual({
    local: {},
    session: {},
  })
  await page.getByRole('button', { name: 'Sair da conta' }).click()
  await expect(page.getByRole('heading', { name: 'Bem-vindo de volta' })).toBeVisible()
  await expect(page.getByLabel('Email', { exact: true })).toBeVisible()
  expect(logoutCount).toBe(1)
  await expect(page.getByText(user.email, { exact: true })).toHaveCount(0)
})

test('validação de senha e confirmação impede cadastro inválido', async ({ page }) => {
  let requests = 0
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/auth/register', (route) => {
    requests++
    return route.fulfill({ status: 500 })
  })
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill(user.name)
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill('curta')
  await page.getByLabel('Confirmar senha', { exact: true }).fill('curta')
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('15 a 128')
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('não coincidem')
  expect(requests).toBe(0)
})

test('email duplicado informa conflito sem autenticar', async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/auth/register', (route) =>
    route.fulfill({ status: 409, json: { error: 'EMAIL_ALREADY_REGISTERED' } }),
  )
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill(user.name)
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByLabel('Confirmar senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('email já está cadastrado')
  await expect(page.getByRole('heading', { name: 'Crie a sua conta' })).toBeVisible()
})

test('senha comum mostra a orientação do servidor', async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/auth/register', (route) =>
    route.fulfill({
      status: 400,
      json: { error: 'WEAK_PASSWORD', message: 'Essa senha é comum ou fácil de adivinhar.' },
    }),
  )
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill(user.name)
  await page.getByLabel('Email', { exact: true }).fill(user.email)
  await page.getByLabel('Senha', { exact: true }).fill(password)
  await page.getByLabel('Confirmar senha', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('senha é comum')
})

test('login inválido permite nova tentativa e senha pode ser exibida', async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/auth/login', (route) => route.fulfill({ status: 401, json: { error: 'UNAUTHORIZED' } }))
  await page.goto('/#login')
  await fillLogin(page, 'senha incorreta')
  await expect(page.getByRole('alert')).toContainText('Email ou senha inválidos')
  await expect(page.getByRole('button', { name: 'Entrar', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: 'Mostrar senha', exact: true }).click()
  await expect(page.getByLabel('Senha', { exact: true })).toHaveAttribute('type', 'text')
  await page.getByRole('button', { name: 'Ocultar senha', exact: true }).click()
  await expect(page.getByLabel('Senha', { exact: true })).toHaveAttribute('type', 'password')
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('excesso de tentativas mostra o tempo de espera informado pelo servidor', async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/auth/login', (route) =>
    route.fulfill({
      status: 429,
      headers: { 'Retry-After': '900' },
      json: { error: 'TOO_MANY_ATTEMPTS', message: 'Muitas tentativas em pouco tempo. Tente novamente em 15 minutos.' },
    }),
  )
  await page.goto('/#login')
  await fillLogin(page)
  await expect(page.getByRole('alert')).toContainText('Tente novamente em 15 minutos')
  await expect(page.getByRole('button', { name: 'Entrar', exact: true })).toBeEnabled()
})

test('falha de consulta permite recuperação e sessão expirada remove dados', async ({ page }) => {
  let status = 500
  await page.route('**/api/auth/me', (route) => route.fulfill({ status, json: status === 200 ? session : {} }))
  await page.goto('/#account')
  await expect(page.getByRole('alert')).toContainText('Não foi possível consultar sua sessão')
  status = 200
  await page.getByRole('button', { name: 'Tentar novamente', exact: true }).click()
  await expect(page.getByText(user.name, { exact: true })).toBeVisible()
  status = 401
  await page.reload()
  await expect(page.getByLabel('Email', { exact: true })).toBeVisible()
  await expect(page.getByText(user.name, { exact: true })).toHaveCount(0)
})

test('falha no logout mantém a conta e permite repetir', async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: session }))
  await page.route('**/api/auth/logout', (route) => route.fulfill({ status: 500, json: {} }))
  await page.goto('/#account')
  await page.getByRole('button', { name: 'Sair da conta' }).click()
  await expect(page.getByRole('alert')).toContainText('Não foi possível concluir')
  await expect(page.getByText(user.name, { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Sair da conta' })).toBeEnabled()
})
