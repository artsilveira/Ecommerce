import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const key = 'casa.cart.v1'
const product = (price = 19.99, stock = 3) => ({
  id: 1,
  name: 'Moldura Essencial',
  slug: 'essencial',
  description: 'Moldura para fotografia.',
  material: 'Madeira e vidro',
  category: { id: 1, name: 'Molduras', slug: 'molduras' },
  featured: false,
  images: [],
  variants: [
    {
      id: 11,
      sku: 'WHITE-20X30',
      widthCm: 20,
      heightCm: 30,
      measurementReference: 'INTERNAL',
      finish: 'Branca',
      price,
      availableQuantity: stock,
    },
    {
      id: 12,
      sku: 'BLACK-30X40',
      widthCm: 30,
      heightCm: 40,
      measurementReference: 'EXTERNAL',
      finish: 'Preta',
      price: 24.9,
      availableQuantity: 2,
    },
  ],
})
async function seed(page: Page, items: unknown) {
  await page.addInitScript(({ key, items }) => localStorage.setItem(key, JSON.stringify({ version: 1, items })), {
    key,
    items,
  })
}

test.beforeEach(async ({ page }) => {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/products/1', (route) => route.fulfill({ json: product() }))
})

test('agrupa mesma variação, separa acabamentos, atualiza, persiste e remove', async ({ page }) => {
  await page.goto('/#product/1')
  const add = page.getByRole('button', { name: 'Adicionar ao carrinho' })
  await add.click()
  await add.click()
  await expect(page.getByRole('link', { name: 'Carrinho (2)', exact: true })).toBeVisible()
  await page.getByLabel('Medida e acabamento').selectOption('12')
  await add.click()
  await page.getByRole('link', { name: 'Carrinho (3)', exact: true }).click()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/64,88/)
  await expect(page.locator('.cart-line')).toHaveCount(2)
  await page.getByLabel('Quantidade de WHITE-20X30', { exact: true }).fill('3')
  await page.getByLabel('Quantidade de WHITE-20X30', { exact: true }).press('Tab')
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/84,87/)
  const saved = await page.evaluate((key) => JSON.parse(localStorage.getItem(key)!), key)
  expect(saved).toEqual({
    version: 1,
    items: [
      { productId: 1, variantId: 11, quantity: 3 },
      { productId: 1, variantId: 12, quantity: 1 },
    ],
  })
  await page.reload()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/84,87/)
  await page.getByRole('button', { name: 'Remover BLACK-30X40', exact: true }).click()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/59,97/)
  await page.getByRole('button', { name: 'Remover WHITE-20X30', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Seu carrinho está vazio' })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Seu carrinho está vazio' })).toBeVisible()
})

test('limita adições pelo estoque acumulado e rejeita quantidade fracionária', async ({ page }) => {
  await page.goto('/#product/1')
  await page.getByLabel('Quantidade de produto selecionado', { exact: true }).fill('3')
  await page.getByLabel('Quantidade de produto selecionado', { exact: true }).press('Tab')
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Quantidade indisponível' })).toBeVisible()
  await page.getByRole('link', { name: 'Carrinho (3)', exact: true }).click()
  await page.getByLabel('Quantidade de WHITE-20X30', { exact: true }).fill('1.5')
  await page.getByLabel('Quantidade de WHITE-20X30', { exact: true }).press('Tab')
  await expect(page.getByRole('alert')).toContainText('quantidade inteira')
  await expect(page.getByLabel('Quantidade de WHITE-20X30', { exact: true })).toHaveValue('3')
  await expect(page.getByRole('button', { name: 'Aumentar quantidade de WHITE-20X30' })).toBeDisabled()
})

test('preço vem da API e redução de estoque é sinalizada sem apagar quantidade', async ({ page }) => {
  await seed(page, [{ productId: 1, variantId: 11, quantity: 3, price: 0.01, name: 'Preço adulterado' }])
  let price = 29.99
  let stock = 1
  await page.route('**/api/products/1', (route) => route.fulfill({ json: product(price, stock) }))
  await page.goto('/#cart')
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/89,97/)
  await expect(page.getByRole('alert')).toContainText('apenas 1 unidade disponível')
  await expect(page.getByLabel('Quantidade de WHITE-20X30', { exact: true })).toHaveValue('3')
  await page.getByRole('button', { name: 'Diminuir quantidade de WHITE-20X30' }).click()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/29,99/)
  price = 39.99
  stock = 3
  await page.getByRole('button', { name: 'Atualizar preços e estoque' }).click()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/39,99/)
})

test('produto removido e variação inativa preservam linha e impedem subtotal incompleto', async ({ page }) => {
  await seed(page, [
    { productId: 1, variantId: 999, quantity: 1 },
    { productId: 2, variantId: 22, quantity: 1 },
  ])
  await page.route('**/api/products/2', (route) => route.fulfill({ status: 404, json: {} }))
  await page.goto('/#cart')
  await expect(page.getByRole('alert')).toHaveCount(2)
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText('A conferir')
  await expect(page.locator('.cart-line')).toHaveCount(2)
  await page.getByRole('button', { name: 'Remover variação 999', exact: true }).click()
  await page.getByRole('button', { name: 'Remover variação 22', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Seu carrinho está vazio' })).toBeVisible()
})

test('falha de rede mantém itens, permite repetir e não mostra subtotal parcial', async ({ page }) => {
  await seed(page, [{ productId: 1, variantId: 11, quantity: 2 }])
  let fail = true
  await page.route('**/api/products/1', (route) => (fail ? route.abort() : route.fulfill({ json: product() })))
  await page.goto('/#cart')
  await expect(page.getByRole('alert')).toContainText('Seus itens foram mantidos')
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText('A conferir')
  fail = false
  await page.getByRole('button', { name: 'Atualizar preços e estoque' }).click()
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/39,98/)
  await expect(page.getByLabel('Quantidade de WHITE-20X30', { exact: true })).toHaveValue('2')
})

test('estoque zero bloqueia adição e sinaliza carrinho existente', async ({ page }) => {
  await seed(page, [{ productId: 1, variantId: 11, quantity: 2 }])
  await page.route('**/api/products/1', (route) => route.fulfill({ json: product(19.99, 0) }))
  await page.goto('/#product/1')
  await expect(page.getByRole('button', { name: 'Variação esgotada', exact: true })).toBeDisabled()
  await page.getByRole('link', { name: 'Carrinho (2)', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('está esgotada')
  await expect(page.getByLabel('Quantidade de WHITE-20X30', { exact: true })).toBeDisabled()
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})

test('conteúdo local inválido não quebra a página e armazenamento bloqueado avisa', async ({ page }) => {
  await page.addInitScript((key) => localStorage.setItem(key, '{invalid'), key)
  await page.goto('/#cart')
  await expect(page.getByRole('alert')).toContainText('Não foi possível recuperar')
  await expect(page.getByRole('heading', { name: 'Seu carrinho está vazio' })).toBeVisible()
  await page.evaluate(() => {
    Storage.prototype.setItem = () => {
      throw new DOMException('Blocked', 'QuotaExceededError')
    }
  })
  await page.goto('/#product/1')
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  await expect(page.getByRole('alert')).toContainText('apenas nesta página')
  await expect(page.getByRole('link', { name: 'Carrinho (1)', exact: true })).toBeVisible()
})

test('alterações em outra aba sincronizam a quantidade do carrinho', async ({ page, context }) => {
  await page.goto('/#product/1')
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  const other = await context.newPage()
  await other.goto('/#home')
  await expect(other.getByRole('link', { name: 'Carrinho (1)', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Adicionar ao carrinho' }).click()
  await expect(other.getByRole('link', { name: 'Carrinho (2)', exact: true })).toBeVisible()
})
test('subtotal mantém centavos exatos mesmo acima do limite seguro de inteiros Number', async ({ page }) => {
  const variants = Array.from({ length: 100 }, (_, index) => ({
    ...product().variants[0],
    id: index + 1,
    sku: `LARGE-${index + 1}`,
    price: 9999999999.99,
    availableQuantity: 99,
  }))
  await seed(
    page,
    variants.map((variant) => ({ productId: 1, variantId: variant.id, quantity: 99 })),
  )
  await page.route('**/api/products/1', (route) => route.fulfill({ json: { ...product(), variants } }))
  await page.goto('/#cart')
  await expect(page.getByLabel('Subtotal dos produtos')).toHaveText(/98\.999\.999\.999\.901,00/)
})
