import { useState } from 'react'
import { Activity, Check, Clock, LoaderCircle, RotateCcw, ShieldCheck, TriangleAlert, CircleX } from 'lucide-react'
import { updateReservation, type Report, type ReservationAction, type Winner } from './api'

type Props = {
  report?: Report
  running: boolean
  buyers: number
  onUpdating: (busy: boolean) => void
}

const localTime = new Intl.DateTimeFormat('tr-TR', { timeStyle: 'medium' })
type Outcome = Awaited<ReturnType<typeof updateReservation>>['outcome']

function Winners({ report, onUpdating }: { report: Report, onUpdating: Props['onUpdating'] }) {
  const [drop, setDrop] = useState(report.drop)
  const [busy, setBusy] = useState<{ id: string, action: ReservationAction }>()
  const [outcomes, setOutcomes] = useState<Record<string, Outcome>>({})
  const [failure, setFailure] = useState<{ id: string, message: string }>()

  async function submit(winner: Winner, action: ReservationAction) {
    if (busy) return
    const id = winner.buyerId
    setBusy({ id, action })
    onUpdating(true)
    setFailure(undefined)
    try {
      const result = await updateReservation(drop, winner, action)
      setDrop(result.drop)
      setOutcomes(previous => ({ ...previous, [id]: result.outcome }))
    } catch (e) {
      setFailure({ id, message: e instanceof Error ? e.message : 'İşlem başarısız.' })
    } finally {
      setBusy(undefined)
      onUpdating(false)
    }
  }

  return (
    <section className="card winners">
      <h2>Kazananlar <span>{report.winners.length}</span></h2>
      <p>Tekrar denemek süreyi uzatmaz. İptal edilen çifti bu satışta başka bir alıcı alabilir.</p>
      <ul>
        {report.winners.map(winner => (
          <li key={winner.buyerId}>
            <div className="winner">
              <div>
                <strong>Alıcı #{winner.buyerNumber}</strong>
                <time dateTime={winner.expiresAt}>Bitiş {localTime.format(new Date(winner.expiresAt))}</time>
              </div>
              <code>{winner.reservationId}</code>
              <div className="winner-actions">
                <button disabled={!!busy} onClick={() => submit(winner, 'retry')}
                  aria-label={`Alıcı #${winner.buyerNumber} için isteği tekrarla`}>
                  {busy?.id === winner.buyerId && busy.action === 'retry' ? <LoaderCircle className="spin" /> : <RotateCcw />}
                  İsteği tekrarla
                </button>
                <button className="cancel" disabled={!!busy || !drop.winningBuyerIds.includes(winner.buyerId)}
                  onClick={() => submit(winner, 'cancel')} aria-label={`Alıcı #${winner.buyerNumber} rezervasyonunu iptal et`}>
                  {busy?.id === winner.buyerId && busy.action === 'cancel' ? <LoaderCircle className="spin" /> : <CircleX />}
                  İptal et
                </button>
              </div>
            </div>
            {outcomes[winner.buyerId] === 'CANCELLED' &&
              <p className="expired" role="status"><CircleX /> İptal edildi. Son kontrolde {drop.available} çift satışa açıktı.</p>}
            {outcomes[winner.buyerId] === 'EXPIRED' &&
              <p className="expired" role="status"><Clock /> Süresi doldu. Son kontrolde {drop.available} çift satışa açıktı.</p>}
            {outcomes[winner.buyerId] === 'RESERVED' && drop.winningBuyerIds.includes(winner.buyerId) &&
              <p className="confirmed" role="status"><Check /> Aynı rezervasyon döndü. Son kontrolde {drop.available} çift satışa açıktı.</p>}
            {failure?.id === winner.buyerId && <p role="alert">{failure.message}</p>}
          </li>
        ))}
      </ul>
    </section>
  )
}

export default function Results({ report, running, buyers, onUpdating }: Props) {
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
      {result?.verified && <Winners report={result} onUpdating={onUpdating} />}
    </>
  )
}
