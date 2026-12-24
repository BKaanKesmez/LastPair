import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { randomBytes, randomUUID } from 'node:crypto'
import test from 'node:test'

test('Compose serves the panel and keeps reservations in PostgreSQL', async (t) => {
  // Use an isolated volume and let Docker assign free host ports.
  const env = {
    ...process.env,
    COMPOSE_PROJECT_NAME: `lastpair-test-${randomUUID()}`,
    DB_PASSWORD: randomBytes(32).toString('hex'),
    RESERVATION_TTL: '',
    APP_PORT: '0',
    DB_PORT: '0',
  }
  function compose(...args) {
    return execFileSync('docker', ['compose', '-f', 'compose.yaml', ...args], {
      cwd: new URL('../', import.meta.url), env, encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'inherit'],
    }).trim()
  }
  function start(build) {
    try {
      compose('up', build, '--detach', '--wait', '--wait-timeout', '120')
    } catch (error) {
      console.error(compose('logs', '--tail', '60'))
      throw error
    }
    const address = compose('port', 'app', '8091')
    assert.match(address, /^127\.0\.0\.1:\d+$/)
    return `http://${address}`
  }
  t.after(() => compose('down', '--volumes', '--rmi', 'local'))
  const base = start('--build')
  const page = await fetch(base)
  assert.equal(page.status, 200)
  const script = (await page.text()).match(/src="(\/assets\/[^"]+\.js)"/)
  assert.ok(script, 'Missing built React entry point')
  const asset = await fetch(base + script[1])
  assert.equal(asset.status, 200)
  assert.match(asset.headers.get('content-type'), /javascript/)

  const simulation = await fetch(`${base}/api/simulations?buyers=500&stock=3`, { method: 'POST' })
  if (!simulation.ok) console.error(compose('logs', '--tail', '100', 'app'))
  assert.equal(simulation.status, 200, 'Simulation request failed')
  const report = await simulation.json()
  assert.equal(report.verified, true)
  assert.equal(report.buyers, 500)
  assert.equal(report.drop.initialStock, 3)
  assert.equal(report.reserved, 3)
  assert.equal(report.soldOut, 497)
  assert.equal(report.drop.available, 0)
  assert.equal(new Set(report.winners.map(w => w.buyerId)).size, 3)

  // Recreate both containers while retaining the test volume.
  compose('down')
  const restarted = start('--no-build')
  const winner = report.winners[0]
  assert.ok(winner.reservationId)
  const path = `/api/drops/${report.drop.id}/reservations/${winner.buyerId}`
  const retry = await fetch(restarted + path, { method: 'PUT' })
  assert.equal(retry.status, 200)
  const receipt = await retry.json()
  assert.equal(receipt.reservationId, winner.reservationId)
  assert.ok(winner.expiresAt)
  assert.equal(receipt.expiresAt, winner.expiresAt)
  for (let attempt = 0; attempt < 2; attempt++) {
    const cancellation = await fetch(restarted + path, { method: 'DELETE' })
    assert.equal(cancellation.status, 200)
    const cancelled = await cancellation.json()
    assert.equal(cancelled.outcome, 'CANCELLED')
    assert.equal(cancelled.reservationId, winner.reservationId)
  }
  const sale = await fetch(`${restarted}/api/drops/${report.drop.id}`)
  assert.equal(sale.status, 200)
  const after = await sale.json()
  assert.equal(after.available, 1)
  assert.equal(after.winningBuyerIds.length, 2)
  assert.ok(!after.winningBuyerIds.includes(winner.buyerId))
  const count = compose('exec', '-T', 'db', 'psql', '-U', 'lastpair', '-d', 'lastpair',
    '-Atc', `SELECT count(*), count(cancelled_at), count(*) FILTER (WHERE expires_at - reserved_at = INTERVAL '5 minutes')
             FROM reservations`)
  assert.equal(count, '3|1|3')
})
