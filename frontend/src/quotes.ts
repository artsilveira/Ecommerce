export interface QuoteRequest {
  productType: string
  widthCm: number
  heightCm: number
  measurementReference: string
  desiredFinish: string
  requiresPrinting: boolean
  notes: string
}
export interface Quote extends QuoteRequest {
  id: number
  status: string
  cancellationReason?: string
  createdAt: string
  requiresManualReview: boolean
  customer: { id: number; name: string; email: string }
}
export interface QuotePage {
  items: Quote[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface QuoteCreation {
  quote: Quote
  replayed: boolean
}
export interface PendingQuote {
  key: string
  request: QuoteRequest
}
const storageKey = (userId: number) => `casa.quote.pending.${userId}`
export const quoteStatus: Record<string, string> = {
  RECEIVED: 'Recebido',
  UNDER_REVIEW: 'Em análise',
  RESPONDED: 'Respondido',
  APPROVED: 'Aprovado',
  EXPIRED: 'Expirado',
  CANCELLED: 'Cancelado',
}
export const pieceNames: Record<string, string> = { FRAME: 'Moldura', ARTWORK: 'Quadro', MIRROR: 'Espelho' }
export function readPendingQuote(userId: number): PendingQuote | null {
  try {
    const raw = sessionStorage.getItem(storageKey(userId))
    if (!raw) return null
    const value = JSON.parse(raw) as Partial<PendingQuote>
    if (
      !value ||
      typeof value.key !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value.key) ||
      !value.request ||
      typeof value.request !== 'object'
    )
      throw new Error()
    const body = value.request
    if (
      !Object.hasOwn(pieceNames, body.productType) ||
      !['INTERNAL', 'EXTERNAL'].includes(body.measurementReference) ||
      !Number.isFinite(body.widthCm) ||
      body.widthCm <= 0 ||
      body.widthCm > 999999.99 ||
      !Number.isFinite(body.heightCm) ||
      body.heightCm <= 0 ||
      body.heightCm > 999999.99 ||
      typeof body.requiresPrinting !== 'boolean' ||
      (body.productType === 'MIRROR' && body.requiresPrinting) ||
      typeof body.desiredFinish !== 'string' ||
      !body.desiredFinish.trim() ||
      body.desiredFinish.length > 120 ||
      typeof body.notes !== 'string' ||
      !body.notes.trim() ||
      body.notes.length > 2000
    )
      throw new Error()
    return {
      key: value.key,
      request: {
        productType: body.productType,
        widthCm: body.widthCm,
        heightCm: body.heightCm,
        measurementReference: body.measurementReference,
        desiredFinish: body.desiredFinish,
        requiresPrinting: body.requiresPrinting,
        notes: body.notes,
      },
    }
  } catch {
    throw new Error(
      'Não foi possível recuperar a confirmação de orçamento. Verifique o armazenamento temporário do navegador.',
    )
  }
}
export function savePendingQuote(userId: number, request: QuoteRequest): PendingQuote {
  const pending = { key: crypto.randomUUID(), request }
  try {
    sessionStorage.setItem(storageKey(userId), JSON.stringify(pending))
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador para enviar sem duplicar a solicitação.')
  }
  return pending
}
export function clearPendingQuote(userId: number) {
  sessionStorage.removeItem(storageKey(userId))
}
