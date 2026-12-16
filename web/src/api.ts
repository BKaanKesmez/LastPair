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
  outcome: 'RESERVED' | 'SOLD_OUT'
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
  if (!response.ok) {
    throw new Error(problems[response.status] ?? `Sunucu hatası (HTTP ${response.status}). Tekrar dene.`)
  }
  return response.json()
}

export async function simulate(stock: number, buyers: number) {
  const report = await request<Report>(`/simulations?buyers=${buyers}&stock=${stock}`, 'POST')
  if (!report.drop || !Array.isArray(report.winners)) {
    throw new Error('Simülasyon yanıtı eksik. Sunucunun güncel sürümünü çalıştır.')
  }
  return report
}

export async function retryReservation(drop: Drop, winner: Winner) {
  const sale = '/drops/' + encodeURIComponent(drop.id)
  const receipt = await request<Receipt>(sale + '/reservations/' + encodeURIComponent(winner.buyerId), 'PUT')
  const after = await request<Drop>(sale, 'GET')
  const sameReservation = receipt.outcome === 'RESERVED' && receipt.dropId === drop.id
    && receipt.buyerId === winner.buyerId && receipt.reservationId === winner.reservationId
  const sameDrop = after.id === drop.id && after.available === drop.available
    && after.initialStock === drop.initialStock
    && after.winningBuyerIds.length === drop.winningBuyerIds.length
    && drop.winningBuyerIds.every(id => after.winningBuyerIds.includes(id))
  if (!sameReservation || !sameDrop) {
    throw new Error('Rezervasyon kimliği, kazananlar veya stok değişti. Tekrar doğrulanamadı.')
  }
  return receipt
}
