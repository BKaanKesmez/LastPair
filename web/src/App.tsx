import { useRef, useState, type FormEvent } from 'react'
import {
  CircleHelp, LoaderCircle, Minus, Play, Plus, RotateCcw, SlidersHorizontal, X,
} from 'lucide-react'
import { simulate, type Report } from './api'
import Results from './Results'

type SettingProps = {
  label: string
  id: string
  min: number
  max: number
  value: string
  onChange: (value: string) => void
}

function Setting({ label, id, min, max, value, onChange }: SettingProps) {
  const n = Number(value)
  const valid = Number.isInteger(n) && n >= min && n <= max
  const position = valid ? (n - min) / (max - min) * 100 : 0
  return (
    <div className="setting">
      <div className="row">
        <label htmlFor={id}>{label}</label>
        <div className="stepper">
          <button type="button" aria-label={label + ' azalt'} disabled={n <= min}
            onClick={() => onChange(String(Math.min(n - 1, max)))}><Minus /></button>
          <input type="number" id={id} min={min} max={max} step="1" required
            value={value} onChange={e => onChange(e.target.value)} aria-invalid={!valid} />
          <button type="button" aria-label={label + ' artır'} disabled={n >= max}
            onClick={() => onChange(String(Math.max(n + 1, min)))}><Plus /></button>
        </div>
      </div>
      <input type="range" aria-label={label + ' kaydırıcısı'} min={min} max={max}
        value={valid ? n : min} onChange={e => onChange(e.target.value)}
        style={{ backgroundSize: position + '% 100%' }} />
      <div className="bounds row"><span>{min}</span>
        {!valid && <span role="alert">Tam sayı gir ({min}–{max})</span>}
        <span>{max}</span>
      </div>
    </div>
  )
}

function Header() {
  const help = useRef<HTMLDialogElement>(null)
  return (
    <header>
      <div className="wrap row">
        <div className="brand"><img src="/mark.svg" width="34" alt="" />LastPair</div>
        <div className="nav">
          <span className="local">Yerel demo</span>
          <button className="help" onClick={() => help.current?.showModal()}>
            <CircleHelp /> Nasıl çalışır?
          </button>
        </div>
      </div>
      <dialog ref={help} aria-labelledby="help-title">
        <div className="row">
          <h2 id="help-title">Nasıl çalışır?</h2>
          <button aria-label="Kapat" onClick={() => help.current?.close()}><X /></button>
        </div>
        <ol>
          <li>Başlangıç stoğunu ve alıcı sayısını seç. Her simülasyon yeni bir satış açar.</li>
          <li>Spring Boot her alıcı için ayrı bir görev başlatır. Bir alıcı en fazla bir çift ayırabilir.</li>
          <li>Kareler alıcıları gösterir. “Doğrulandı” sonucu, kazananların ve kalan stoğun veritabanıyla eşleştiğini belirtir.</li>
          <li>Bir kazananın isteğini tekrar gönder. Panel ilk rezervasyon kimliğini ve satışın son durumunu kontrol eder.</li>
          <li>Bitişten önce “İptal et” ile çifti stoğa geri ver. Aynı alıcı bu satışta yeniden rezervasyon yapamaz.</li>
        </ol>
        <p>Süre, uygulama içindeki yarışa aittir. Ağ gecikmesini veya ödeme işlemini kapsamaz.</p>
      </dialog>
    </header>
  )
}

export default function App() {
  const [stock, setStock] = useState('3')
  const [buyers, setBuyers] = useState('500')
  const [report, setReport] = useState<Report>()
  const [running, setRunning] = useState(false)
  const [error, setError] = useState('')
  const [updating, setUpdating] = useState(false)
  const busy = running || updating

  async function run(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !event.currentTarget.checkValidity()) return
    setRunning(true)
    setError('')
    try {
      setReport(await simulate(Number(stock), Number(buyers)))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Simülasyon başlatılamadı.')
    } finally {
      setRunning(false)
    }
  }

  return (
    <>
      <Header />
      <main className="wrap">
        <h1>Rezervasyon simülatörü</h1>
        <p className="intro">Aynı anda gelen alıcıların sınırlı stoğu nasıl paylaştığını test et.</p>
        <div className="setup">
          <section className="product" aria-label="Ürün">
            <div className="row">
              <span className="sku">LP-01-42</span>
              <span className="size">EU 42</span>
            </div>
            <img src="/runner.svg" className="shoe" alt="Turuncu detaylı beyaz koşu ayakkabısı" />
            <div className="product-name">LastPair <em>01</em></div>
          </section>
          <form className="card controls" onSubmit={run}>
            <fieldset disabled={busy}>
              <div className="row">
                <h2><SlidersHorizontal /> Simülasyon ayarları</h2>
                <button type="button" className="reset" onClick={() => {
                  setStock('3')
                  setBuyers('500')
                  setError('')
                }}><RotateCcw /> Sıfırla</button>
              </div>
              <Setting label="Başlangıç stoğu (çift)" id="stock" min={1} max={100} value={stock} onChange={setStock} />
              <Setting label="Alıcı sayısı" id="buyers" min={2} max={500} value={buyers} onChange={setBuyers} />
              <button className="primary" type="submit">
                {running ? <><LoaderCircle className="spin" /> Simülasyon çalışıyor…</>
                  : <><Play fill="currentColor" /> Simülasyonu başlat</>}
              </button>
            </fieldset>
            {error && <p role="alert">{error}</p>}
          </form>
        </div>
        <Results key={report?.drop.id} report={report} running={running}
          buyers={Number(buyers)} onUpdating={setUpdating} />
      </main>
    </>
  )
}
