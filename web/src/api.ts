type Drop = {
  id: string
  initialStock: number
  available: number
  winningBuyerIds: string[]
}

export type Winner = {
  buyerNumber: number
  buyerId: string
  reservationId: string
  expiresAt: string
}

export type Report = {
  drop: Drop
  buyers: number
  reserved: number
  soldOut: number
  elapsedMs: number
  verified: boolean
  winners: Winner[]
}

type Receipt = {
  dropId: string
  buyerId: string
  reservationId: string
  outcome: 'RESERVED' | 'EXPIRED'
  expiresAt: string
}

const problems: Record<number, string> = {
  400: 'Stok ve alıcı sayılarını kontrol et.',
  404: 'Satış bulunamadı. Yeni bir simülasyon başlat.',
  409: 'Bu alıcı için stok kalmadı.',
  429: 'Başka bir simülasyon çalışıyor. Biraz bekleyip tekrar dene.',
}

async function request<T>(path: string, method: 'POST' | 'PUT' | 'GET'): Promise<T> {
  let response: Response
  try {
    response = await fetch('/api' + path, { method, signal: AbortSignal.timeout(30000) })
  } catch {
    throw new Error('API yanıt vermedi. LastPair sunucusunun çalıştığını kontrol et.')
  }
  if (!response.ok && !(method === 'PUT' && response.status === 410)) {
    throw new Error(problems[response.status] ?? `Sunucu hatası (HTTP ${response.status}). Tekrar dene.`)
  }
  return response.json()
}

export async function simulate(stock: number, buyers: number) {
  const report = await request<Report>(`/simulations?buyers=${buyers}&stock=${stock}`, 'POST')
  if (!report.drop || !Array.isArray(report.winners)
      || report.winners.some(winner => !Number.isFinite(Date.parse(winner.expiresAt)))) {
    throw new Error('Simülasyon yanıtı eksik. Sunucunun güncel sürümünü çalıştır.')
  }
  return report
}

export async function retryReservation(drop: Drop, winner: Winner) {
  const sale = '/drops/' + encodeURIComponent(drop.id)
  const receipt = await request<Receipt>(sale + '/reservations/' + encodeURIComponent(winner.buyerId), 'PUT')
  const after = await request<Drop>(sale, 'GET')
  const sameReservation = receipt.dropId === drop.id && receipt.expiresAt === winner.expiresAt
    && receipt.buyerId === winner.buyerId && receipt.reservationId === winner.reservationId
  const sameDrop = after.id === drop.id && after.initialStock === drop.initialStock
  if (sameReservation && sameDrop && receipt.outcome === 'EXPIRED'
      && !after.winningBuyerIds.includes(winner.buyerId)
      && after.available + after.winningBuyerIds.length === after.initialStock) {
    return { outcome: receipt.outcome, available: after.available }
  }
  const unchanged = after.available === drop.available
    && after.winningBuyerIds.length === drop.winningBuyerIds.length
    && drop.winningBuyerIds.every(id => after.winningBuyerIds.includes(id))
  if (!sameReservation || !sameDrop || receipt.outcome !== 'RESERVED' || !unchanged) {
    throw new Error('Rezervasyon kimliği, kazananlar veya stok değişti. Tekrar doğrulanamadı.')
  }
  return { outcome: receipt.outcome, available: after.available }
}
