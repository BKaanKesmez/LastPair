import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import App from './App'

const drop = { id: 'sale', initialStock: 3, available: 1, winningBuyerIds: ['a', 'b'] }
const expiresAt = '2035-01-01T12:05:00Z'
const report = {
  buyers: 2, reserved: 2, soldOut: 0, winners: [
    { buyerNumber: 2, buyerId: 'a', reservationId: 'ticket-a', expiresAt },
    { buyerNumber: 1, buyerId: 'b', reservationId: 'ticket-b', expiresAt },
  ], elapsedMs: 7, verified: true, drop,
}
const receipt = { dropId: 'sale', buyerId: 'b', reservationId: 'ticket-b', outcome: 'RESERVED', expiresAt }

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function start() {
  fireEvent.click(screen.getByRole('button', { name: 'Simülasyonu başlat' }))
}

function metric(label: string) {
  return screen.getByText(label).nextElementSibling?.textContent
}

function simulate(response = report) {
  const fetchMock = vi.fn().mockResolvedValueOnce(Response.json(response))
  vi.stubGlobal('fetch', fetchMock)
  render(<App />)
  fireEvent.change(screen.getByLabelText('Alıcı sayısı'), { target: { value: '2' } })
  start()
  return fetchMock
}

it('submits the chosen values and checks the selected winner against the original sale', async () => {
  const request = simulate()
  request.mockResolvedValueOnce(Response.json(receipt)).mockResolvedValueOnce(Response.json(drop))
  await screen.findByText('Doğrulandı')
  expect(request).toHaveBeenCalledWith('/api/simulations?buyers=2&stock=3', expect.objectContaining({method: 'POST'}))
  fireEvent.click(screen.getByRole('button', {name: /Alıcı #1 için/}))
  await screen.findByText(/Aynı rezervasyon döndü/)
  expect(request).toHaveBeenNthCalledWith(2, '/api/drops/sale/reservations/b', expect.objectContaining({method: 'PUT'}))
  expect(request).toHaveBeenNthCalledWith(3, '/api/drops/sale', expect.objectContaining({method: 'GET'}))
})

it('shows the deadline and the current stock after the API confirms expiry', async () => {
  const request = simulate()
  request.mockResolvedValueOnce(Response.json({...receipt, outcome: 'EXPIRED'}, {status: 410}))
    .mockResolvedValueOnce(Response.json({...drop, available: 3, winningBuyerIds: []}))
  await screen.findByText('Doğrulandı')
  expect(screen.getAllByRole('time')[0].getAttribute('datetime')).toBe(expiresAt)
  fireEvent.click(screen.getByRole('button', {name: /Alıcı #1 için/}))
  await screen.findByText(/Süresi doldu.*3 çift/)
  expect(metric('Güncel stok')).toBe('3 / 3')
  expect(metric('Aktif rezervasyon')).toBe('0')
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.queryByText(/Aynı rezervasyon döndü/)).toBeNull()
})

it('updates the stock card from zero to one when a sold-out sale has a cancellation', async () => {
  const full = {...drop, initialStock: 1, available: 0, winningBuyerIds: ['b']}
  const request = simulate({...report, drop: full, reserved: 1, soldOut: 1,
    winners: [report.winners[1]]})
  const cancelled = {...receipt, outcome: 'CANCELLED'}
  const released = {...full, available: 1, winningBuyerIds: []}
  request.mockResolvedValueOnce(Response.json(cancelled))
    .mockResolvedValueOnce(Response.json(released))
    .mockResolvedValueOnce(Response.json(cancelled, {status: 410}))
    .mockResolvedValueOnce(Response.json(released))
  const cancel = await screen.findByRole('button', {name: 'Alıcı #1 rezervasyonunu iptal et'})
  expect(metric('Güncel stok')).toBe('0 / 1')
  expect(metric('Aktif rezervasyon')).toBe('1')
  fireEvent.click(cancel)
  await screen.findByText(/İptal edildi/)
  expect(metric('Güncel stok')).toBe('1 / 1')
  expect(metric('Aktif rezervasyon')).toBe('0')
  const retry = screen.getByRole('button', {name: /Alıcı #1 için/})
  fireEvent.click(retry)
  await waitFor(() => expect(retry.hasAttribute('disabled')).toBe(false))
  expect(request).toHaveBeenCalledTimes(5)
  expect(metric('Güncel stok')).toBe('1 / 1')
})

it('cancels one winner, then verifies the other against the updated sale', async () => {
  const request = simulate()
  const updated = {...drop, available: 2, winningBuyerIds: ['a']}
  request.mockResolvedValueOnce(Response.json({...receipt, outcome: 'CANCELLED'}))
    .mockResolvedValueOnce(Response.json(updated))
    .mockResolvedValueOnce(Response.json({...receipt, buyerId: 'a', reservationId: 'ticket-a'}))
    .mockResolvedValueOnce(Response.json(updated))
  const cancel = await screen.findByRole('button', {name: 'Alıcı #1 rezervasyonunu iptal et'})
  fireEvent.click(cancel)
  await screen.findByText(/İptal edildi.*2 çift/)
  expect(metric('Güncel stok')).toBe('2 / 3')
  expect(metric('Aktif rezervasyon')).toBe('1')
  expect(request).toHaveBeenNthCalledWith(2, '/api/drops/sale/reservations/b', expect.objectContaining({method: 'DELETE'}))
  expect(cancel.hasAttribute('disabled')).toBe(true)
  fireEvent.click(screen.getByRole('button', {name: /Alıcı #2 için/}))
  await screen.findByText(/Aynı rezervasyon döndü.*2 çift/)
  expect(screen.queryByRole('alert')).toBeNull()
})

it('shows expiry when cancellation reaches the server too late', async () => {
  const request = simulate()
  request.mockResolvedValueOnce(Response.json({...receipt, outcome: 'EXPIRED'}, {status: 410}))
    .mockResolvedValueOnce(Response.json({...drop, available: 3, winningBuyerIds: []}))
  fireEvent.click(await screen.findByRole('button', {name: 'Alıcı #1 rezervasyonunu iptal et'}))
  await screen.findByText(/Süresi doldu.*3 çift/)
  expect(screen.queryByText(/İptal edildi/)).toBeNull()
})

it('rejects a cancellation if the buyer is still active', async () => {
  const request = simulate()
  request.mockResolvedValueOnce(Response.json({...receipt, outcome: 'CANCELLED'}))
    .mockResolvedValueOnce(Response.json(drop))
  fireEvent.click(await screen.findByRole('button', {name: 'Alıcı #1 rezervasyonunu iptal et'}))
  expect((await screen.findByRole('alert')).textContent).toContain('İptal doğrulanamadı')
  expect(metric('Güncel stok')).toBe('1 / 3')
})

it.each([
  [{...receipt, reservationId: 'another'}, drop],
  [{...receipt, expiresAt: '2035-01-01T12:10:00Z'}, drop],
  [receipt, {...drop, available: 0}],
  [receipt, {...drop, winningBuyerIds: ['a', 'c']}],
])('rejects changes to the original reservation or sale', async (retry, after) => {
  const request = simulate()
  request.mockResolvedValueOnce(Response.json(retry)).mockResolvedValueOnce(Response.json(after))
  fireEvent.click(await screen.findByRole('button', {name: /Alıcı #1 için/}))
  expect((await screen.findByRole('alert')).textContent).toContain('Tekrar doğrulanamadı')
})

it('blocks invalid stock and buyer counts, and restores the demo values', () => {
  const request = vi.fn()
  vi.stubGlobal('fetch', request)
  render(<App />)
  const stock = screen.getByLabelText('Başlangıç stoğu (çift)') as HTMLInputElement
  const buyers = screen.getByLabelText('Alıcı sayısı') as HTMLInputElement
  fireEvent.change(stock, { target: { value: '0' } })
  fireEvent.change(buyers, { target: { value: '501' } })
  start()
  expect(request).not.toHaveBeenCalled()
  fireEvent.click(screen.getByText('Sıfırla'))
  expect([stock.value, buyers.value]).toEqual(['3', '500'])
})

it('explains a busy API and allows another attempt', async () => {
  const request = vi.fn().mockResolvedValueOnce(new Response(null, {status: 429}))
    .mockResolvedValueOnce(Response.json({...report, verified: false}))
  vi.stubGlobal('fetch', request)
  render(<App />)
  start()
  expect((await screen.findByRole('alert')).textContent).toContain('Başka bir simülasyon')
  start()
  await screen.findByText('Doğrulanamadı')
  expect(screen.queryByRole('heading', {name: /Yarışı kazananlar/})).toBeNull()
})
