import { useState } from 'react'
import { Activity, Check, Clock, LoaderCircle, RotateCcw, ShieldCheck, TriangleAlert } from 'lucide-react'
import { retryReservation, type Report, type Winner } from './api'

type Props = {
  report?: Report
  running: boolean
  buyers: number
  onRetrying: (busy: boolean) => void
}

const localTime = new Intl.DateTimeFormat('tr-TR', { timeStyle: 'medium' })
type RetryResult = Awaited<ReturnType<typeof retryReservation>>

function Winners({ report, onRetrying }: { report: Report, onRetrying: Props['onRetrying'] }) {
  const [busy, setBusy] = useState('')
  const [confirmation, setConfirmation] = useState<Record<string, RetryResult | undefined>>({})
  const [failure, setFailure] = useState<{ id: string, message: string }>()

  async function retry(winner: Winner) {
    if (busy) return
    const id = winner.buyerId
    setBusy(id)
    onRetrying(true)
    setFailure(undefined)
    setConfirmation(previous => ({ ...previous, [id]: undefined }))
    try {
      const result = await retryReservation(report.drop, winner)
      setConfirmation(previous => ({ ...previous, [id]: result }))
    } catch (e) {
      setFailure({ id, message: e instanceof Error ? e.message : 'Tekrar denemesi başarısız.' })
    } finally {
      setBusy('')
      onRetrying(false)
    }
  }

  return (
    <section className="card winners">
      <h2>Kazananlar <span>{report.winners.length}</span></h2>
      <p>İsteği tekrarlayarak rezervasyonu kontrol et. Tekrar denemek süreyi uzatmaz.</p>
      <ul>
        {report.winners.map(winner => (
          <li key={winner.buyerId}>
            <div className="winner">
              <div>
                <strong>Alıcı #{winner.buyerNumber}</strong>
                <time dateTime={winner.expiresAt}>Bitiş {localTime.format(new Date(winner.expiresAt))}</time>
              </div>
              <code>{winner.reservationId}</code>
              <button disabled={!!busy} onClick={() => retry(winner)}
                aria-label={`Alıcı #${winner.buyerNumber} için isteği tekrarla`}>
                {busy === winner.buyerId ? <LoaderCircle className="spin" /> : <RotateCcw />}
                İsteği tekrarla
              </button>
            </div>
            {confirmation[winner.buyerId]?.outcome === 'EXPIRED' &&
              <p className="expired" role="status"><Clock /> Süresi doldu. Son kontrolde {confirmation[winner.buyerId]?.available} çift satışa açıktı.</p>}
            {confirmation[winner.buyerId]?.outcome === 'RESERVED' &&
              <p className="confirmed" role="status"><Check /> Aynı rezervasyon döndü. Kalan stok değişmedi ({report.drop.available} çift).</p>}
            {failure?.id === winner.buyerId && <p role="alert">{failure.message}</p>}
          </li>
        ))}
      </ul>
    </section>
  )
}

export default function Results({ report, running, buyers, onRetrying }: Props) {
  const result = running ? undefined : report
  const count = result?.buyers ?? (Number.isInteger(buyers) && buyers >= 2 && buyers <= 500 ? buyers : 0)
  const numbers = new Set(result?.winners.map(winner => winner.buyerNumber))
  return (
    <>
      <section className="card results" aria-label="Simülasyon sonucu">
        <div className="row">
          <h2><Activity /> {result ? 'Son simülasyon' : 'Alıcı dağılımı'}</h2>
          <div role="status">
            {result ? (result.verified
              ? <span className="status ok"><ShieldCheck /> Doğrulandı</span>
              : <span className="status warn"><TriangleAlert /> Doğrulanamadı</span>)
              : <span className="status">{running ? 'Çalışıyor' : 'Başlamadı'}</span>}
          </div>
        </div>
        {result && <dl>
          <div><dt>Rezerve edilen</dt><dd>{result.reserved}</dd></div>
          <div><dt>Stok bulamayan</dt><dd>{result.soldOut}</dd></div>
          <div><dt>Yarış sonu stoğu</dt><dd>{result.drop.available} <small>/ {result.drop.initialStock}</small></dd></div>
          <div><dt>İşlem süresi</dt><dd>{result.elapsedMs} <small>ms</small></dd></div>
        </dl>}
        <div className="chart-info row">
          <span>{count} alıcı · Her kare bir alıcı</span>
          <div className="legend">
            {result ? <><span className="reserved">Kazandı</span><span>Stok tükendi</span></>
              : <span>Bekliyor</span>}
          </div>
        </div>
        <div className={'grid' + (running ? ' active' : '')} aria-hidden="true">
          {Array.from({length: count}, (_, i) =>
            <i key={i} className={numbers.has(i + 1) ? 'won' : ''}
              title={`Alıcı #${i + 1}`} />)}
        </div>
      </section>
      {result?.verified && <Winners report={result} onRetrying={onRetrying} />}
    </>
  )
}
