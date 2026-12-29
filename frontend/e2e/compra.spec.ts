import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'
import { readdir, readFile } from 'node:fs/promises'
import path from 'node:path'

const senha = 'Moldura de cedro na varanda azul'

const pasta = path.join(import.meta.dirname, '..', 'test-results', 'outbox')

async function emailCom(texto: string) {
  await expect
    .poll(
      async () => {
        for (const arquivo of await readdir(pasta).catch(() => [])) {
          const conteudo = await readFile(path.join(pasta, arquivo), 'utf8')
          if (conteudo.includes(texto)) return conteudo
        }
        return ''
      },
      { timeout: 60_000 },
    )
    .toContain(texto)
}

async function linkDeConfirmacao(email: string) {
  let link: string | undefined
  await expect
    .poll(
      async () => {
        const arquivos = await readdir(pasta).catch(() => [])
        for (const arquivo of arquivos) {
          const conteudo = await readFile(path.join(pasta, arquivo), 'utf8')
          if (conteudo.includes(`To: ${email}`)) link = /http\S+#confirm-email\/[A-Za-z0-9_-]{43}/.exec(conteudo)?.[0]
        }
        return link
      },
      { timeout: 10_000 },
    )
    .toBeTruthy()
  return link!
}

async function criarConta(page: Page) {
  const email = `cliente.${Date.now()}@exemplo.test`
  await page.goto('/#register')
  await page.getByLabel('Nome', { exact: true }).fill('Cliente Ponta a Ponta')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByLabel('Confirmar senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Criar conta', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Conta criada com sucesso' })).toBeVisible()
  const link = new URL(await linkDeConfirmacao(email))
  await page.goto(`/${link.hash}`)
  await expect(page.getByRole('status').filter({ hasText: 'Email confirmado' })).toBeVisible()
  await page.goto('/#login')
  await page.getByLabel('Email', { exact: true }).fill(email)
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
  test.setTimeout(120_000)
  await criarConta(page)
  await fecharPedido(page)
  await page.getByRole('button', { name: 'Simular pagamento', exact: true }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' })).toHaveCount(0)

  await page.reload()
  await expect(page.getByRole('status').filter({ hasText: /^Confirmado$/ })).toBeVisible()

  const numero = /\d+/.exec((await page.getByRole('heading', { name: /^Pedido #\d+$/ }).textContent()) ?? '')?.[0]
  await emailCom(`O pedido #${numero} foi pago e já pode ser separado.`)
})

test('cliente cancela pedido pendente e a reserva volta ao estoque', async ({ page }) => {
  await criarConta(page)
  await fecharPedido(page)
  await page.getByRole('button', { name: 'Cancelar pedido e liberar reserva' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Cancelado' })).toBeVisible()
  await expect(page.getByText('A reserva foi liberada.', { exact: false })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Simular pagamento', exact: true })).toHaveCount(0)
})
