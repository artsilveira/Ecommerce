import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const admin = { id: 7, name: 'Operador', email: 'operador@exemplo.test', role: 'ADMIN' }
const session = { user: admin, csrfToken: 'csrf-catalog' }
const categories = {
  items: [
    { id: 1, name: 'Molduras', slug: 'molduras', active: true, productCount: 4 },
    { id: 2, name: 'Espelhos', slug: 'espelhos', active: false, productCount: 1 },
  ],
}
const product = {
  id: 9,
  categoryId: 1,
  categoryName: 'Molduras',
  categoryActive: true,
  name: 'Moldura Clássica',
  slug: 'moldura-classica',
  description: 'Madeira maciça.',
  material: 'Pinus',
  featured: false,
  active: false,
  variants: [] as object[],
  images: [] as object[],
}
const variant = {
  id: 31,
  sku: 'CLASSICA-30X40',
  widthCm: 30,
  heightCm: 40.5,
  measurementReference: 'INTERNAL',
  finish: 'Preto fosco',
  price: 89.9,
  stockQuantity: 5,
  reservedQuantity: 0,
  availableQuantity: 5,
  active: true,
}
async function setup(page: Page, role = 'ADMIN') {
  await page.route('**/api/auth/me', (route) => route.fulfill({ json: { ...session, user: { ...admin, role } } }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/admin/catalog/categories', (route) =>
    route.request().method() === 'GET' ? route.fulfill({ json: categories }) : route.fallback(),
  )
}

test('cliente não acessa a administração do catálogo', async ({ page }) => {
  await setup(page, 'CUSTOMER')
  let requests = 0
  await page.route('**/api/admin/catalog/**', (route) => {
    requests++
    return route.fulfill({ status: 403 })
  })
  await page.goto('/#admin/catalog')
  await expect(page.getByRole('alert')).toContainText('Acesso restrito')
  expect(requests).toBe(0)
})

test('lista filtra por busca, categoria e situação', async ({ page }) => {
  await setup(page)
  const queries: URL[] = []
  await page.route('**/api/admin/catalog/products?*', (route) => {
    const url = new URL(route.request().url())
    queries.push(url)
    return route.fulfill({
      json: {
        items: [
          {
            id: 9,
            name: 'Moldura Clássica',
            slug: 'moldura-classica',
            categoryId: 1,
            categoryName: 'Molduras',
            categoryActive: true,
            active: true,
            featured: true,
            variantCount: 2,
            activeVariantCount: 1,
            startingPrice: 89.9,
            imageCount: 0,
          },
        ],
        page: 1,
        pageSize: 20,
        hasNext: false,
      },
    })
  })
  await page.goto('/#admin/catalog')
  await expect(page.getByRole('heading', { name: 'Moldura Clássica' })).toBeVisible()
  await expect(page.getByText('1 de 2 variações ativas')).toBeVisible()
  await page.getByLabel('Buscar nome ou SKU').fill('CLASSICA')
  await page.getByRole('combobox', { name: /^Categoria/ }).selectOption('1')
  await page.getByLabel('Situação').selectOption('INACTIVE')
  await page.getByRole('button', { name: 'Filtrar produtos' }).click()
  await expect.poll(() => queries.at(-1)?.searchParams.get('status')).toBe('INACTIVE')
  expect(queries.at(-1)?.searchParams.get('q')).toBe('CLASSICA')
  expect(queries.at(-1)?.searchParams.get('categoryId')).toBe('1')
})

test('cria categoria e produto com endereço gerado sem acentos', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 20, hasNext: false } }),
  )
  let categoryBody: unknown
  await page.route('**/api/admin/catalog/categories', (route) => {
    if (route.request().method() !== 'POST') return route.fallback()
    categoryBody = route.request().postDataJSON()
    expect(route.request().headers()['x-csrf-token']).toBe(session.csrfToken)
    return route.fulfill({
      status: 201,
      json: { id: 3, name: 'Quadros Decorativos', slug: 'quadros-decorativos', active: true, productCount: 0 },
    })
  })
  await page.goto('/#admin/catalog')
  await page.getByLabel('Nome da nova categoria').fill('Quadros Decorativos')
  await expect(page.getByLabel('Endereço da nova categoria')).toHaveValue('quadros-decorativos')
  await page.getByRole('button', { name: 'Criar categoria' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Categoria criada.' })).toBeVisible()
  expect(categoryBody).toEqual({ name: 'Quadros Decorativos', slug: 'quadros-decorativos', active: true })

  let productBody: unknown
  await page.route('**/api/admin/catalog/products', (route) => {
    productBody = route.request().postDataJSON()
    return route.fulfill({ status: 201, json: product })
  })
  await page.route('**/api/admin/catalog/products/9', (route) => route.fulfill({ json: product }))
  await page.getByRole('link', { name: 'Cadastrar produto' }).click()
  await page.getByLabel('Nome do produto').fill('Moldura Clássica Pátina')
  await expect(page.getByLabel('Endereço do produto no site')).toHaveValue('moldura-classica-patina')
  await page.getByLabel('Descrição').fill(' Madeira maciça.\nAcompanha vidro. ')
  await page.getByLabel('Material').fill('Pinus')
  await page.getByLabel('Mostrar nos destaques da página inicial').check()
  await page.getByRole('button', { name: 'Criar produto' }).click()
  await expect(page).toHaveURL(/#admin\/catalog\/product\/9$/)
  expect(productBody).toEqual({
    categoryId: 1,
    name: 'Moldura Clássica Pátina',
    slug: 'moldura-classica-patina',
    description: 'Madeira maciça.\nAcompanha vidro.',
    material: 'Pinus',
    featured: true,
  })
  await expect(page.getByText('Nenhuma variação cadastrada')).toBeVisible()
})

test('variação usa chave única, aceita vírgula e não duplica no clique duplo ou na repetição', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/products/9', (route) => route.fulfill({ json: product }))
  const keys: string[] = []
  let calls = 0
  await page.route('**/api/admin/catalog/products/9/variants', async (route) => {
    calls++
    keys.push(route.request().headers()['idempotency-key'])
    expect(route.request().postDataJSON()).toEqual({
      sku: 'CLASSICA-30X40',
      initialStock: 5,
      widthCm: 30,
      heightCm: 40.5,
      measurementReference: 'INTERNAL',
      finish: 'Preto fosco',
      price: 89.9,
      active: true,
    })
    if (calls === 1) return route.abort()
    await new Promise((resolve) => setTimeout(resolve, 200))
    return route.fulfill({ status: 200, json: { product: { ...product, variants: [variant] }, replayed: true } })
  })
  await page.goto('/#admin/catalog/product/9')
  await page.getByLabel('Código do modelo (ex.: DOURADA-30X40)').fill('classica-30x40')
  await expect(page.getByLabel('Código do modelo (ex.: DOURADA-30X40)')).toHaveValue('CLASSICA-30X40')
  await page.getByLabel('Estoque inicial').fill('5')
  const form = page.getByRole('form', { name: 'Nova variação' })
  await form.getByLabel('Largura (cm)').fill('30')
  await form.getByLabel('Altura (cm)').fill('40,5')
  await form.getByLabel('Acabamento').fill('Preto fosco')
  await form.getByLabel('Preço (R$)').fill('89,90')
  await form.getByRole('button', { name: 'Cadastrar variação' }).click()
  await expect(form.getByRole('alert')).toContainText('Não foi possível confirmar a resposta')
  await form.getByRole('button', { name: 'Cadastrar variação' }).evaluate((button) => {
    ;(button as HTMLButtonElement).click()
    ;(button as HTMLButtonElement).click()
  })
  await expect(page.getByText('Nenhum estoque adicional foi lançado')).toBeVisible()
  expect(calls).toBe(2)
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  expect(keys[1]).toBe(keys[0])
  await expect(page.getByText('Estoque físico 5 · Reservado 0 · Disponível 5')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Ajustar estoque →' })).toHaveAttribute('href', '#admin/inventory/31')
})

test('ativar sem variação mostra a orientação do servidor e edição de variação usa PUT', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/products/9', (route) =>
    route.request().method() === 'PUT'
      ? route.fulfill({
          status: 409,
          json: {
            error: 'PRODUCT_WITHOUT_ACTIVE_VARIANT',
            message: 'Cadastre e ative ao menos uma variação antes de colocar o produto à venda.',
          },
        })
      : route.fulfill({ json: { ...product, variants: [variant] } }),
  )
  let variantRequest: { method: string; body: unknown } | undefined
  await page.route('**/api/admin/catalog/variants/31', (route) => {
    variantRequest = { method: route.request().method(), body: route.request().postDataJSON() }
    return route.fulfill({ json: { ...product, variants: [{ ...variant, price: 99.5, active: false }] } })
  })
  await page.goto('/#admin/catalog/product/9')
  await page.getByLabel('Produto à venda').check()
  await page.getByRole('button', { name: 'Salvar produto' }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'Cadastre e ative ao menos uma variação' })).toBeVisible()
  const edit = page.getByRole('form', { name: 'Editar variação CLASSICA-30X40' })
  await edit.getByLabel('Preço (R$)').fill('99,50')
  await edit.getByLabel('Variação ativa').uncheck()
  await edit.getByRole('button', { name: 'Salvar variação' }).click()
  await expect(page.getByText(/99,50 · Inativa/)).toBeVisible()
  expect(variantRequest).toEqual({
    method: 'PUT',
    body: {
      widthCm: 30,
      heightCm: 40.5,
      measurementReference: 'INTERNAL',
      finish: 'Preto fosco',
      price: 99.5,
      active: false,
    },
  })
})

test('imagens validam endereço, mudam de ordem e pedem confirmação para remover', async ({ page }) => {
  await setup(page)
  const images = [
    { id: 1, imageUrl: '/images/a.webp', altText: 'Frente', displayOrder: 0 },
    { id: 2, imageUrl: '/images/b.webp', altText: 'Lado', displayOrder: 1 },
  ]
  await page.route('**/api/admin/catalog/products/9', (route) => route.fulfill({ json: { ...product, images } }))
  const calls: string[] = []
  await page.route('**/api/admin/catalog/products/9/images', (route) => {
    calls.push(`POST ${JSON.stringify(route.request().postDataJSON())}`)
    return route.fulfill({
      status: 201,
      json: {
        ...product,
        images: [...images, { id: 3, imageUrl: '/images/c.webp', altText: 'Parede', displayOrder: 2 }],
      },
    })
  })
  await page.route('**/api/admin/catalog/images/**', (route) => {
    calls.push(`${route.request().method()} ${new URL(route.request().url()).pathname}`)
    return route.fulfill({ json: { ...product, images: [images[1], images[0]] } })
  })
  await page.goto('/#admin/catalog/product/9')
  await page.getByLabel('Descrição da foto').fill('Parede')
  await page.getByRole('button', { name: 'Adicionar foto' }).click()
  await expect(page.getByRole('alert')).toContainText('Escolha uma foto')
  await page.getByText('Usar o endereço de uma imagem da internet').click()
  await page.getByLabel('Endereço da imagem').fill('javascript:alert(1)')
  await page.getByRole('button', { name: 'Adicionar foto' }).click()
  await expect(page.getByRole('alert')).toContainText('https://')
  expect(calls).toEqual([])
  await page.getByLabel('Endereço da imagem').fill('/images/c.webp')
  await page.getByRole('button', { name: 'Adicionar foto' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Foto adicionada.' })).toBeVisible()
  await page.getByRole('button', { name: 'Descer imagem 1' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Ordem atualizada.' })).toBeVisible()
  await page.getByRole('button', { name: 'Remover imagem 1' }).click()
  expect(calls).toHaveLength(2)
  await page.getByRole('button', { name: 'Confirmar remoção' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Imagem removida.' })).toBeVisible()
  expect(calls).toEqual([
    'POST {"imageUrl":"/images/c.webp","altText":"Parede"}',
    'POST /api/admin/catalog/images/1/move-down',
    'DELETE /api/admin/catalog/images/2',
  ])
})

test('foto do computador é reduzida, enviada em JPEG e adicionada ao produto', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/products/9', (route) => route.fulfill({ json: { ...product, images: [] } }))
  const uploads: { type: string | null; csrf: string | null; jpeg: boolean }[] = []
  await page.route('**/api/admin/uploads/products', (route) => {
    const request = route.request()
    const body = request.postDataBuffer()
    uploads.push({
      type: request.headers()['content-type'] ?? null,
      csrf: request.headers()['x-csrf-token'] ?? null,
      jpeg: Boolean(body && body[0] === 0xff && body[1] === 0xd8 && body[2] === 0xff),
    })
    return route.fulfill({ status: 201, json: { imageUrl: '/uploads/products/foto.jpg' } })
  })
  const added: unknown[] = []
  await page.route('**/api/admin/catalog/products/9/images', (route) => {
    added.push(route.request().postDataJSON())
    return route.fulfill({
      status: 201,
      json: {
        ...product,
        images: [{ id: 5, imageUrl: '/uploads/products/foto.jpg', altText: 'Moldura na parede', displayOrder: 0 }],
      },
    })
  })
  await page.goto('/#admin/catalog/product/9')
  const png = await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 640
    canvas.height = 480
    const context = canvas.getContext('2d')!
    context.fillStyle = '#8b5a2b'
    context.fillRect(0, 0, 640, 480)
    const blob = await new Promise<Blob>((resolve) => canvas.toBlob((value) => resolve(value!), 'image/png'))
    return Array.from(new Uint8Array(await blob.arrayBuffer()))
  })
  await page.getByLabel('Foto', { exact: true }).setInputFiles({
    name: 'moldura.png',
    mimeType: 'image/png',
    buffer: Buffer.from(png),
  })
  await expect(page.getByRole('img', { name: 'Foto escolhida' })).toBeVisible()
  await page.getByLabel('Descrição da foto').fill('Moldura na parede')
  await page.getByRole('button', { name: 'Adicionar foto' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Foto adicionada.' })).toBeVisible()
  expect(uploads).toEqual([{ type: 'image/jpeg', csrf: session.csrfToken, jpeg: true }])
  expect(added).toEqual([{ imageUrl: '/uploads/products/foto.jpg', altText: 'Moldura na parede' }])
  await expect(page.getByRole('img', { name: 'Moldura na parede' })).toBeVisible()
  await expect(page.getByText('/uploads/products/foto.jpg')).toHaveCount(0)
})

test('foto pequena demais é recusada ao ser escolhida, sem envio', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/products/9', (route) => route.fulfill({ json: { ...product, images: [] } }))
  let uploaded = false
  await page.route('**/api/admin/uploads/products', (route) => {
    uploaded = true
    return route.fulfill({ status: 201, json: { imageUrl: '/uploads/products/foto.jpg' } })
  })
  await page.goto('/#admin/catalog/product/9')
  const png = await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 120
    canvas.height = 90
    canvas.getContext('2d')!.fillRect(0, 0, 120, 90)
    const blob = await new Promise<Blob>((resolve) => canvas.toBlob((value) => resolve(value!), 'image/png'))
    return Array.from(new Uint8Array(await blob.arrayBuffer()))
  })
  await page.getByLabel('Foto', { exact: true }).setInputFiles({
    name: 'pequena.png',
    mimeType: 'image/png',
    buffer: Buffer.from(png),
  })
  await expect(page.getByRole('alert')).toContainText('pequena demais')
  await expect(page.getByLabel('Foto', { exact: true })).toHaveAccessibleDescription(/pequena demais/)
  await expect(page.getByRole('img', { name: 'Foto escolhida' })).toHaveCount(0)
  expect(uploaded).toBe(false)
})
