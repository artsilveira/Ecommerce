import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const senha = 'Moldura de cedro na varanda azul'

async function criarConta(page: Page) {
  const email = `cliente.${Date.now()}@exemplo.test`
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill('Cliente Ponta a Ponta')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByLabel('Confirmar senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Conta criada com sucesso' })).toBeVisible()
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await expect(page.getByText(email, { exact: true })).toBeVisible()
}

async function fecharPedido(page: Page) {
  await page.goto('/#catalog')
  await page
    .getByRole('link', { name: /Moldura Clássica/ })
    .first()
    .click()
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  await expect(page.getByRole('link', { name: 'Carrinho (1)', exact: true })).toBeVisible()
  await page.goto('/#checkout')
  await page.getByRole('button', { name: 'Revisar preços e disponibilidade' }).click()
  await expect(page.getByRole('region', { name: 'Revisão do pedido' })).toContainText('89,90')
  await page.getByRole('button', { name: 'Confirmar pedido e reservar itens' }).click()
  await expect(page.getByRole('heading', { name: /^Pedido #\d+$/ })).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: 'Aguardando pagamento' })).toBeVisible()
}

test('cliente cria conta, compra com retirada e paga', async ({ page }) => {
  await criarConta(page)
  await fecharPedido(page)
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' })).toHaveCount(0)

  await page.reload()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
})

test('cliente cancela pedido pendente e a reserva volta ao estoque', async ({ page }) => {
  await criarConta(page)
  await fecharPedido(page)
  await page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Cancelado' })).toBeVisible()
  await expect(page.getByText('A reserva foi liberada.', { exact: false })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
})
