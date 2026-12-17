import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const token = 'b'.repeat(43)
const user = { id: 12, name: 'Nova Cliente', email: 'nova@exemplo.test', role: 'CUSTOMER', emailVerified: false }

async function mockBase(page: Page, me: object | null) {
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/store', (route) =>
    route.fulfill({ json: { name: 'Casa das Molduras', demo: true, faq: [] } }),
  )
  await page.route('**/api/auth/me', (route) =>
    me
      ? route.fulfill({ json: { user: me, csrfToken: 'csrf-teste' } })
      : route.fulfill({ status: 401, json: { error: 'UNAUTHORIZED' } }),
  )
}

test('conta sem email confirmado vê o aviso e pede um novo link', async ({ page }) => {
  await mockBase(page, user)
  const headers: (string | undefined)[] = []
  await page.route('**/api/auth/email-verification/resend', async (route) => {
    headers.push(route.request().headers()['x-csrf-token'])
    await route.fulfill({ status: 202, json: { email: user.email } })
  })
  await page.goto('/#account')
  const notice = page.getByRole('region', { name: 'Confirme seu email' })
  await expect(notice).toContainText('nova@exemplo.test')
  await notice.getByRole('button', { name: 'Reenviar link' }).click()
  await expect(notice.getByRole('status')).toContainText('Enviamos um novo link para nova@exemplo.test')
  expect(headers).toEqual(['csrf-teste'])
})

test('limite de reenvio mostra a mensagem do servidor', async ({ page }) => {
  await mockBase(page, user)
  await page.route('**/api/auth/email-verification/resend', (route) =>
    route.fulfill({
      status: 429,
      json: { error: 'TOO_MANY_CONFIRMATION_EMAILS', message: 'Já enviamos vários links nesta última hora.' },
    }),
  )
  await page.goto('/#account')
  await page.getByRole('button', { name: 'Reenviar link' }).click()
  await expect(page.getByRole('alert')).toContainText('Já enviamos vários links nesta última hora.')
})

test('sem confirmar, checkout e orçamento mostram o aviso no lugar do formulário', async ({ page }) => {
  await mockBase(page, user)
  await page.goto('/#checkout')
  await expect(page.getByRole('region', { name: 'Confirme seu email' })).toContainText('fechar o pedido')
  await expect(page.getByRole('button', { name: 'Revisar preços e disponibilidade' })).toHaveCount(0)
  await page.goto('/#personalize')
  await expect(page.getByRole('region', { name: 'Confirme seu email' })).toContainText('pedir um orçamento')
})

test('conta confirmada não vê o aviso', async ({ page }) => {
  await mockBase(page, { ...user, emailVerified: true })
  await page.goto('/#account')
  await expect(page.getByText('Você está conectado.')).toBeVisible()
  await expect(page.getByRole('region', { name: 'Confirme seu email' })).toHaveCount(0)
})

test('link válido confirma o email e tira o código do endereço', async ({ page }) => {
  await mockBase(page, null)
  const bodies: unknown[] = []
  await page.route('**/api/auth/email-verification/confirm', async (route) => {
    bodies.push(route.request().postDataJSON())
    await route.fulfill({ json: { confirmed: true } })
  })
  await page.goto(`/#confirm-email/${token}`)
  await expect(page.getByRole('heading', { name: 'Confirmação de email' })).toBeFocused()
  await expect(page.getByRole('status')).toContainText('Email confirmado')
  await expect(page).toHaveURL(/#confirm-email$/)
  expect(bodies).toEqual([{ token }])
})

test('link usado ou incompleto mostra o erro sem confirmar', async ({ page }) => {
  await mockBase(page, null)
  let calls = 0
  await page.route('**/api/auth/email-verification/confirm', (route) => {
    calls++
    return route.fulfill({ status: 400, json: { error: 'INVALID_CONFIRMATION_TOKEN', message: 'x' } })
  })
  await page.goto(`/#confirm-email/${token}`)
  await expect(page.getByRole('alert')).toContainText('inválido, já foi usado ou expirou')
  await expect(page.getByRole('link', { name: 'Entrar na conta' })).toBeVisible()
  await page.goto('/#confirm-email/abc')
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('incompleto')
  expect(calls).toBe(1)
})
