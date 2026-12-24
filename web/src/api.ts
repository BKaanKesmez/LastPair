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
  outcome: 'RESERVED' | 'EXPIRED' | 'CANCELLED'
  expiresAt: string
}

const problems: Record<number, string> = {
  400: 'Stok ve alıcı sayılarını kontrol et.',
  404: 'Satış veya rezervasyon bulunamadı. Yeni bir simülasyon başlat.',
  409: 'Bu alıcı için stok kalmadı.',
  429: 'Başka bir simülasyon çalışıyor. Biraz bekleyip tekrar dene.',
}

async function request<T>(path: string, method: 'POST' | 'PUT' | 'GET' | 'DELETE'): Promise<T> {
  let response: Response
  try {
    response = await fetch('/api' + path, { method, signal: AbortSignal.timeout(30000) })
  } catch {
    throw new Error('API yanıt vermedi. LastPair sunucusunun çalıştığını kontrol et.')
  }
  const ended = response.status === 410 && (method === 'PUT' || method === 'DELETE')
  if (!response.ok && !ended) {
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

export type ReservationAction = 'retry' | 'cancel'

export async function updateReservation(drop: Drop, winner: Winner, action: ReservationAction) {
  const sale = '/drops/' + encodeURIComponent(drop.id)
  const path = sale + '/reservations/' + encodeURIComponent(winner.buyerId)
  const receipt = await request<Receipt>(path, action === 'cancel' ? 'DELETE' : 'PUT')
  const after = await request<Drop>(sale, 'GET')
  const sameReservation = receipt.dropId === drop.id && receipt.expiresAt === winner.expiresAt
    && receipt.buyerId === winner.buyerId && receipt.reservationId === winner.reservationId
  const sameDrop = after.id === drop.id && after.initialStock === drop.initialStock
  const released = (receipt.outcome === 'EXPIRED' || receipt.outcome === 'CANCELLED')
    && !after.winningBuyerIds.includes(winner.buyerId)
    && after.available + after.winningBuyerIds.length === after.initialStock
  const unchanged = action === 'retry' && receipt.outcome === 'RESERVED'
    && after.available === drop.available
    && after.winningBuyerIds.length === drop.winningBuyerIds.length
    && drop.winningBuyerIds.every(id => after.winningBuyerIds.includes(id))
  if (!sameReservation || !sameDrop || (!unchanged && !released)) {
    if (action === 'cancel') throw new Error('İptal doğrulanamadı. Rezervasyon ve stok bilgilerini kontrol et.')
    throw new Error('Rezervasyon kimliği, kazananlar veya stok değişti. Tekrar doğrulanamadı.')
  }
  return { outcome: receipt.outcome, drop: after }
}
