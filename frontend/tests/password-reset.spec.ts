import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const token = 'a'.repeat(43)
const neutral =
  'Se o email estiver cadastrado, enviaremos um link para redefinir a senha. Confira também a caixa de spam.'
const newPassword = 'Uma nova frase longa de teste!'

async function mockBase(page: Page) {
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: { error: 'UNAUTHORIZED' } }))
}

test.beforeEach(async ({ page }) => {
  await mockBase(page)
})

test('login oferece recuperação e o pedido mostra resposta neutra', async ({ page }) => {
  const requests: unknown[] = []
  await page.route('**/api/auth/password-reset/request', async (route) => {
    requests.push(route.request().postDataJSON())
    await route.fulfill({ status: 202, json: { message: neutral } })
  })
  await page.goto('/#login')
  await page.getByRole('link', { name: 'Esqueci minha senha' }).click()
  await expect(page).toHaveURL(/#forgot-password$/)
  await expect(page.getByRole('heading', { name: 'Esqueci minha senha' })).toBeFocused()
  await page.getByLabel('Email', { exact: true }).fill('ana.teste@exemplo.test')
  await page.getByRole('button', { name: 'Enviar link' }).click()
  await expect(page.getByRole('status').filter({ hasText: neutral })).toBeVisible()
  expect(requests).toEqual([{ email: 'ana.teste@exemplo.test' }])
  await page.getByRole('link', { name: 'Voltar para entrar' }).click()
  await expect(page.getByRole('heading', { name: 'Bem-vindo de volta' })).toBeVisible()
})

test('link válido redefine a senha, limpa o token do endereço e leva ao login', async ({ page }) => {
  const bodies: unknown[] = []
  await page.route('**/api/auth/password-reset/confirm', async (route) => {
    bodies.push(route.request().postDataJSON())
    await route.fulfill({ json: { message: 'Senha redefinida. Entre com a nova senha.' } })
  })
  await page.goto(`/#reset-password/${token}`)
  await expect(page.getByRole('heading', { name: 'Criar nova senha' })).toBeVisible()
  await expect(page).toHaveURL(/#reset-password$/)
  await page.getByLabel('Nova senha', { exact: true }).fill('curta')
  await page.getByLabel('Confirmar nova senha', { exact: true }).fill('curta')
  await page.getByRole('button', { name: 'Salvar nova senha' }).click()
  await expect(page.getByRole('alert')).toContainText('de 15 a 128 caracteres')
  await page.getByLabel('Nova senha', { exact: true }).fill(newPassword)
  await page.getByLabel('Confirmar nova senha', { exact: true }).fill(newPassword + 'x')
  await page.getByRole('button', { name: 'Salvar nova senha' }).click()
  await expect(page.getByRole('alert')).toContainText('não coincidem')
  expect(bodies).toEqual([])
  await page.getByLabel('Confirmar nova senha', { exact: true }).fill(newPassword)
  await page.getByRole('button', { name: 'Salvar nova senha' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Senha redefinida' })).toBeVisible()
  expect(bodies).toEqual([{ token, password: newPassword }])
  expect(await page.evaluate(() => ({ local: { ...localStorage }, session: { ...sessionStorage } }))).toEqual({
    local: {},
    session: {},
  })
  await page.getByRole('link', { name: 'Entrar com a nova senha' }).click()
  await expect(page.getByRole('heading', { name: 'Bem-vindo de volta' })).toBeVisible()
})

test('link vencido ou usado mostra orientação para pedir outro', async ({ page }) => {
  await page.route('**/api/auth/password-reset/confirm', (route) =>
    route.fulfill({ status: 400, json: { error: 'INVALID_RESET_TOKEN', message: 'Link inválido.' } }),
  )
  await page.goto(`/#reset-password/${token}`)
  await page.getByLabel('Nova senha', { exact: true }).fill(newPassword)
  await page.getByLabel('Confirmar nova senha', { exact: true }).fill(newPassword)
  await page.getByRole('button', { name: 'Salvar nova senha' }).click()
  await expect(page.getByRole('alert')).toContainText('inválido, já foi usado ou expirou')
  await expect(page.getByLabel('Nova senha', { exact: true })).toBeEnabled()
})

test('endereço sem token válido não exibe o formulário', async ({ page }) => {
  await page.goto('/#reset-password/abc')
  await expect(page.getByText('Este link de redefinição está incompleto.')).toBeVisible()
  await expect(page.getByLabel('Nova senha', { exact: true })).toHaveCount(0)
  await page.getByRole('link', { name: 'Solicitar novo link' }).click()
  await expect(page.getByRole('heading', { name: 'Esqueci minha senha' })).toBeVisible()
})

test('tela de recuperação funciona em 360 px sem rolagem horizontal', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto('/#forgot-password')
  await expect(page.getByRole('heading', { name: 'Esqueci minha senha' })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBe(0)
})
