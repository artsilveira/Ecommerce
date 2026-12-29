export interface ProposalComponent {
  description: string
  amount: number
}
export interface Proposal {
  id: number
  revisionNumber: number
  createdBy: number
  actorName?: string
  specifications: string
  components: ProposalComponent[]
  legacyCostBreakdown?: string
  productionPrice: number
  productionDays: number
  depositPercentage: number
  createdAt: string
  validUntil: string
  expired: boolean
}
export interface ProposalPage {
  quoteId: number
  quoteStatus: string
  latestRevision: number
  items: Proposal[]
  page: number
  pageSize: number
  hasNext: boolean
  validityDays: number
  depositPercentage: number
}
export interface ProposalRequest {
  expectedRevision: number
  specifications: string
  components: { description: string; amount: string }[]
  productionDays: number
}
export interface Publication {
  proposal: Proposal
  replayed: boolean
}
const name = (userId: number, quoteId: string) => `casa.proposal.pending.${userId}.${quoteId}`
export function readProposal(userId: number, quoteId: string): ProposalRequest | null {
  try {
    const raw = sessionStorage.getItem(name(userId, quoteId))
    if (!raw) return null
    const request = JSON.parse(raw) as ProposalRequest
    if (
      !request ||
      !Number.isInteger(request.expectedRevision) ||
      request.expectedRevision < 0 ||
      request.expectedRevision >= 2147483647 ||
      typeof request.specifications !== 'string' ||
      !request.specifications.trim() ||
      request.specifications.length > 4000 ||
      !Number.isInteger(request.productionDays) ||
      request.productionDays < 1 ||
      request.productionDays > 365 ||
      !Array.isArray(request.components) ||
      !request.components.length ||
      request.components.length > 20 ||
      request.components.some(
        (row) =>
          !row ||
          typeof row.description !== 'string' ||
          !row.description.trim() ||
          row.description.length > 120 ||
          typeof row.amount !== 'string' ||
          !/^(0|[1-9][0-9]{0,9})(\.[0-9]{1,2})?$/.test(row.amount),
      )
    )
      throw new Error()
    return request
  } catch {
    throw new Error(
      'Não foi possível recuperar a confirmação da proposta. Verifique o armazenamento temporário do navegador.',
    )
  }
}
export function saveProposal(userId: number, quoteId: string, request: ProposalRequest) {
  try {
    sessionStorage.setItem(name(userId, quoteId), JSON.stringify(request))
  } catch {
    throw new Error('Permita o armazenamento temporário do navegador antes de publicar a proposta.')
  }
}
export function clearProposal(userId: number, quoteId: string) {
  sessionStorage.removeItem(name(userId, quoteId))
}
export function proposalTotal(components: { amount: string }[]): string | null {
  let cents = 0n
  for (const row of components) {
    const amount = row.amount.trim().replace(',', '.')
    if (!/^(0|[1-9][0-9]{0,9})(\.[0-9]{1,2})?$/.test(amount)) return null
    const [whole, fraction = ''] = amount.split('.')
    cents += BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'))
  }
  if (cents <= 0n || cents > 999999999999n) return null
  return (cents / 100n).toString() + '.' + (cents % 100n).toString().padStart(2, '0')
}
