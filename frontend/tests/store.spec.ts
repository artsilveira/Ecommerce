import { test, expect } from '@playwright/test'
import type { Page } from '@playwright/test'

const store = {
  name: 'Casa das Molduras',
  demo: true,
  tagline: 'Seus momentos, nossa arte.',
  description: 'Molduras, quadros e espelhos para transformar ambientes.',
  email: 'atendimento@loja.test',
  address: 'Rua das Artes, 120',
  phone: '(11) 4000-1234',
  phoneUrl: 'tel:+551140001234',
  hours: 'Segunda a sexta, 09h às 18h',
  whatsappUrl: 'https://wa.me/5511940001234',
  faq: [
    { question: 'Posso retirar na loja?', answer: 'Sim, a retirada é gratuita.' },
    { question: 'Fazem entrega?', answer: 'Nas zonas Central e Bairros.' },
  ],
}
async function setup(page: Page, info: object = store) {
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: { error: 'UNAUTHENTICATED' } }))
  await page.route('**/api/categories', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/products?*', (route) =>
    route.fulfill({ json: { items: [], page: 1, pageSize: 12, hasNext: false } }),
  )
  await page.route('**/api/store', (route) => route.fulfill({ json: info }))
}

test('página sobre mostra descrição e contatos configurados', async ({ page }) => {
  await setup(page)
  await page.goto('/#about')
  await expect(page.getByRole('heading', { level: 1, name: 'Sobre a loja' })).toBeFocused()
  await expect(page.getByText('Molduras, quadros e espelhos para transformar ambientes.')).toBeVisible()
  await expect(page.locator('#catalog')).toBeHidden()
  const contacts = page.getByRole('region', { name: 'Contato e atendimento' })
  await expect(contacts.getByRole('link', { name: '(11) 4000-1234' })).toHaveAttribute('href', 'tel:+551140001234')
  await expect(contacts.getByRole('link', { name: /WhatsApp/ })).toHaveAttribute('href', 'https://wa.me/5511940001234')
  await expect(contacts.getByRole('link', { name: /WhatsApp/ })).toHaveAttribute('rel', 'noopener noreferrer')
  await expect(contacts.getByRole('link', { name: 'atendimento@loja.test' })).toHaveAttribute(
    'href',
    'mailto:atendimento@loja.test',
  )
  await expect(contacts.getByText('Segunda a sexta, 09h às 18h')).toBeVisible()
  await expect(contacts.getByRole('link', { name: /Instagram|mapa/ })).toHaveCount(0)
})

test('contatos sem link configurado aparecem só como texto', async ({ page }) => {
  await setup(page, { ...store, phoneUrl: undefined, whatsappUrl: undefined })
  await page.goto('/#about')
  const contacts = page.getByRole('region', { name: 'Contato e atendimento' })
  await expect(contacts.getByText('(11) 4000-1234')).toBeVisible()
  await expect(contacts.getByRole('link', { name: '(11) 4000-1234' })).toHaveCount(0)
  await expect(contacts.getByText('WhatsApp')).toHaveCount(0)
  await expect(page.getByRole('contentinfo').getByRole('link', { name: /WhatsApp/ })).toHaveCount(0)
})

test('FAQ abre a resposta ao clicar na pergunta', async ({ page }) => {
  await setup(page)
  await page.goto('/#faq')
  await expect(page.getByRole('heading', { level: 1, name: 'Perguntas frequentes' })).toBeVisible()
  await expect(page.getByText('Sim, a retirada é gratuita.')).toBeHidden()
  await page.getByText('Posso retirar na loja?').click()
  await expect(page.getByText('Sim, a retirada é gratuita.')).toBeVisible()
  await expect(page.getByText('Fazem entrega?')).toBeVisible()
})

test('rodapé usa os dados da loja e leva às páginas institucionais', async ({ page }) => {
  await setup(page, { ...store, name: 'Loja Exemplo', tagline: 'Arte na parede.' })
  await page.goto('/#home')
  const footer = page.getByRole('contentinfo')
  await expect(footer.getByText('Loja Exemplo')).toBeVisible()
  await expect(footer.getByText('Arte na parede.')).toBeVisible()
  await expect(footer.getByRole('link', { name: 'WhatsApp ↗' })).toHaveAttribute('target', '_blank')
  await footer.getByRole('link', { name: 'Perguntas frequentes' }).click()
  await expect(page).toHaveURL(/#faq$/)
  await expect(page.getByRole('heading', { level: 1, name: 'Perguntas frequentes' })).toBeVisible()
})

test('falha ao carregar mostra aviso e tenta de novo', async ({ page }) => {
  await setup(page)
  let calls = 0
  await page.route('**/api/store', (route) => {
    calls++
    return calls === 1 ? route.fulfill({ status: 500 }) : route.fulfill({ json: store })
  })
  await page.goto('/#faq')
  await expect(page.getByRole('alert')).toContainText('Não foi possível carregar as informações da loja')
  await expect(page.getByRole('contentinfo').getByText('Casa das Molduras')).toBeVisible()
  await page.getByRole('button', { name: 'Tentar novamente' }).click()
  await expect(page.getByText('Posso retirar na loja?')).toBeVisible()
})

const realStore = { ...store, demo: false, legalName: 'Molduras Exemplo Ltda', document: '11.222.333/0001-81' }

test('loja real mostra o vendedor e esconde os avisos de demonstração', async ({ page }) => {
  await setup(page, realStore)
  await page.goto('/#about')
  const footer = page.getByRole('contentinfo')
  await expect(footer.getByText('Molduras Exemplo Ltda · CNPJ 11.222.333/0001-81')).toBeVisible()
  await expect(footer.getByText('Projeto de demonstração de ecommerce.')).toHaveCount(0)
  await expect(page.getByText('AMBIENTE DE DEMONSTRAÇÃO')).toHaveCount(0)
  const contacts = page.getByRole('region', { name: 'Contato e atendimento' })
  await expect(contacts.getByText('Molduras Exemplo Ltda · CNPJ 11.222.333/0001-81')).toBeVisible()
})

test('loja de demonstração avisa no topo e no rodapé', async ({ page }) => {
  await setup(page)
  await page.goto('/#home')
  await expect(page.getByText('AMBIENTE DE DEMONSTRAÇÃO')).toBeVisible()
  await expect(page.getByRole('contentinfo').getByText('Projeto de demonstração de ecommerce.')).toBeVisible()
})

test('política de trocas explica a desistência em 7 dias com os dados do vendedor', async ({ page }) => {
  await setup(page, { ...realStore, document: '529.982.247-25' })
  await page.goto('/#home')
  await page.getByRole('contentinfo').getByRole('link', { name: 'Trocas e devoluções' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Trocas e devoluções' })).toBeFocused()
  await expect(page.locator('#catalog')).toBeHidden()
  await expect(page.getByText('Vendedor: Molduras Exemplo Ltda · CPF 529.982.247-25.')).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Desistência da compra' })).toBeVisible()
  await expect(page.getByText(/até 7 dias corridos/)).toBeVisible()
  await expect(page.getByRole('main').getByRole('link', { name: 'atendimento@loja.test' }).first()).toHaveAttribute(
    'href',
    'mailto:atendimento@loja.test',
  )
})

test('política de privacidade cita a LGPD, o Mercado Pago e o contato da loja', async ({ page }) => {
  await setup(page, { ...realStore, email: undefined })
  await page.goto('/#home')
  await page.getByRole('contentinfo').getByRole('link', { name: 'Política de privacidade' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Política de privacidade' })).toBeFocused()
  await expect(page.getByText(/Lei 13\.709\/2018/)).toBeVisible()
  await expect(page.getByText(/não recebe nem guarda os dados do seu\s+cartão/)).toBeVisible()
  await expect(page.getByRole('link', { name: 'os contatos da página Sobre a loja' }).first()).toHaveAttribute(
    'href',
    '#about',
  )
})
