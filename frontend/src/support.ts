export type SupportType = 'CANCELLATION' | 'DAMAGE' | 'EXCHANGE' | 'CHANGE' | 'OTHER'
export interface Refund {
  id: number
  paymentAttemptId?: number
  customOrderPaymentId?: number
  supportRequestId?: number
  amount: number
  status: 'PENDING' | 'APPROVED' | 'DECLINED'
  reason: string
  createdAt: string
  provider: 'SIMULATED' | 'MERCADO_PAGO'
  failureCode?: string
}
export interface SupportRequest {
  id: number
  orderId?: number
  customOrderId?: number
  requestType: SupportType
  description: string
  status: string
  resolution?: string
  resolvedBy?: string
  resolvedAt?: string
  createdAt: string
  target: { status: string; fulfillmentMethod: string; total: number; paid: number; refunded: number }
  customer?: { id: number; name: string; email: string }
  refunds: Refund[]
}
export interface SupportRequestPage {
  items: SupportRequest[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface SupportResult {
  request: SupportRequest
  replayed: boolean
}
export const supportTypes: Record<SupportType, string> = {
  CANCELLATION: 'Cancelamento',
  DAMAGE: 'Avaria',
  EXCHANGE: 'Troca',
  CHANGE: 'Alteração da encomenda',
  OTHER: 'Outro assunto',
}
export const supportStatus: Record<string, string> = {
  OPEN: 'Recebida',
  UNDER_REVIEW: 'Em análise',
  RESOLVED: 'Resolvida',
  REJECTED: 'Recusada',
}
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export function storedKey(name: string) {
  try {
    let key = sessionStorage.getItem(name)
    if (!key || !uuid.test(key)) {
      key = crypto.randomUUID()
      sessionStorage.setItem(name, key)
    }
    return key
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador para continuar com proteção contra duplicidade.')
  }
}
export function clearStoredKey(name: string) {
  try {
    sessionStorage.removeItem(name)
  } catch {
    return
  }
}
