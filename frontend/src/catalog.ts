export interface CatalogCategory {
  id: number
  name: string
  slug: string
  active: boolean
  productCount: number
}
export interface CatalogProductItem {
  id: number
  name: string
  slug: string
  categoryId: number
  categoryName: string
  categoryActive: boolean
  active: boolean
  featured: boolean
  variantCount: number
  activeVariantCount: number
  startingPrice?: number
  imageCount: number
}
export interface CatalogProductList {
  items: CatalogProductItem[]
  page: number
  pageSize: number
  hasNext: boolean
}
export interface CatalogVariant {
  id: number
  sku: string
  widthCm: number
  heightCm: number
  measurementReference: string
  finish: string
  price: number
  stockQuantity: number
  reservedQuantity: number
  availableQuantity: number
  active: boolean
}
export interface CatalogImage {
  id: number
  imageUrl: string
  altText: string
  displayOrder: number
}
export interface CatalogProduct {
  id: number
  categoryId: number
  categoryName: string
  categoryActive: boolean
  name: string
  slug: string
  description: string
  material: string
  featured: boolean
  active: boolean
  variants: CatalogVariant[]
  images: CatalogImage[]
}
export interface VariantResult {
  product: CatalogProduct
  replayed: boolean
}
export function requestOptions(method: string, csrfToken: string, body?: object, key?: string): RequestInit {
  return {
    method,
    headers: {
      'X-CSRF-Token': csrfToken,
      ...(body ? { 'Content-Type': 'application/json; charset=utf-8' } : {}),
      ...(key ? { 'Idempotency-Key': key } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  }
}
export const slugify = (value: string) =>
  value
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 180)
    .replace(/-+$/, '')
export const skuFormat = (value: string) =>
  value
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toUpperCase()
    .replace(/[^A-Z0-9-]/g, '')
export const decimalText = (value: string) => value.trim().replace(',', '.')
export const validDecimal = (value: string) =>
  /^(0|[1-9][0-9]{0,11})(\.[0-9]{1,2})?$/.test(decimalText(value)) && Number(decimalText(value)) > 0
export const validImageUrl = (value: string) =>
  /^https:\/\/[^\s"'<>\\]+$/.test(value.trim()) || /^\/[^/\s"'<>\\][^\s"'<>\\]*$/.test(value.trim())
export const references: Record<string, string> = {
  INTERNAL: 'Interna — imagem ou espelho',
  EXTERNAL: 'Externa — peça completa',
}

export const maxPhotoSide = 1600

export async function preparePhoto(file: File): Promise<Blob> {
  let bitmap: ImageBitmap
  try {
    bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  } catch {
    throw new Error('Não foi possível abrir esta foto. Use uma foto JPG ou PNG.')
  }
  if (Math.min(bitmap.width, bitmap.height) < 200) {
    bitmap.close()
    throw new Error('A foto é pequena demais. Use uma foto com pelo menos 200 pixels de cada lado.')
  }
  const scale = Math.min(1, maxPhotoSide / Math.max(bitmap.width, bitmap.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(bitmap.width * scale)
  canvas.height = Math.round(bitmap.height * scale)
  const context = canvas.getContext('2d')!
  context.fillStyle = '#ffffff'
  context.fillRect(0, 0, canvas.width, canvas.height)
  context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
  bitmap.close()
  for (const quality of [0.85, 0.7, 0.55]) {
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality))
    if (blob && blob.size <= 900 * 1024) return blob
  }
  throw new Error('Não foi possível reduzir a foto. Tente outra foto.')
}
