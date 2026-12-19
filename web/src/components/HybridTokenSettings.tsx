import { useEffect, useState } from 'react'
import { HybridAuth, hasHybridAuth, type HybridTokenStatus } from '../shared/hybrid-auth-plugin.js'

export const HybridTokenSettings = () => {
  const native = hasHybridAuth()
  const [status, setStatus] = useState<HybridTokenStatus | null>(null)
  const [token, setToken] = useState('')
  const [passphrase, setPassphrase] = useState('')
  const [device, setDevice] = useState<{ code: string; userCode: string; uri: string; interval: number; expiresAt: number } | null>(null)
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)

  const refresh = async () => setStatus(await HybridAuth.getTokenStatus())
  useEffect(() => { if (native) void refresh().catch((e) => setMessage(String(e))) }, [native])

  const run = async (action: () => Promise<void>) => {
    setBusy(true); setMessage('')
    try { await action(); await refresh() } catch (e) { setMessage(e instanceof Error ? e.message : String(e)) }
    finally { setBusy(false) }
  }

  const startGitHub = () => run(async () => {
    const flow = await HybridAuth.startGitHubDeviceFlow()
    setDevice({ code: flow.deviceCode, userCode: flow.userCode, uri: flow.verificationUri, interval: flow.interval, expiresAt: Date.now() + flow.expiresIn * 1000 })
    setMessage('Enter the displayed code on GitHub. Keep this screen open.')
  })

  useEffect(() => {
    if (!device) return
    let cancelled = false
    const poll = async () => {
      while (!cancelled && Date.now() < device.expiresAt) {
        await new Promise((resolve) => setTimeout(resolve, device.interval * 1000))
        if (cancelled) return
        try {
          const result = await HybridAuth.pollGitHubDeviceFlow({ deviceCode: device.code })
          if (result.authorized) {
            setDevice(null); setMessage('GitHub connected.'); await refresh(); return
          }
          if (result.error === 'slow_down') device.interval += 5
          else if (result.error !== 'authorization_pending') { setMessage(result.error ?? 'GitHub authorization failed'); setDevice(null); return }
        } catch (e) { setMessage(e instanceof Error ? e.message : String(e)); setDevice(null); return }
      }
      if (!cancelled) { setMessage('GitHub device code expired. Start again.'); setDevice(null) }
    }
    void poll()
    return () => { cancelled = true }
  }, [device?.code])

  if (!native) return null

  return (
    <section className="hybrid-token-settings">
      <h3>DeepSeek Web Token</h3>
      <p>{status?.hasToken ? 'A browser userToken is saved on this device.' : 'No browser userToken saved.'}</p>
      <textarea value={token} onChange={(e) => setToken(e.target.value)} placeholder='Paste userToken or {"value":"..."}' rows={3} />
      <div>
        <button disabled={busy || !token.trim()} onClick={() => void run(async () => {
          await HybridAuth.saveToken({ token }); setToken(''); setMessage('Token validated and saved.')
        })}>Validate and save</button>
        <button disabled={busy || !status?.hasToken} onClick={() => void run(async () => {
          await HybridAuth.clearToken(); setMessage('Token cleared.')
        })}>Clear token</button>
      </div>
      <h3>Encrypted GitHub Gist Backup</h3>
      <p>{status?.hasGitHub ? 'GitHub connected.' : 'Connect GitHub using Device Flow.'} {status?.hasBackup ? 'Private backup linked.' : 'No backup linked.'}</p>
      <button disabled={busy || !!device} onClick={() => void startGitHub()}>Connect GitHub</button>
      {device && <p>GitHub code: <strong>{device.userCode}</strong> <a href={device.uri} target="_blank" rel="noreferrer">Open GitHub device page</a></p>}
      <input type="password" autoComplete="new-password" value={passphrase} onChange={(e) => setPassphrase(e.target.value)} placeholder="Backup passphrase (10+ characters)" />
      <div>
        <button disabled={busy || !status?.hasToken || !status?.hasGitHub || passphrase.length < 10} onClick={() => void run(async () => {
          await HybridAuth.backupToken({ passphrase }); setMessage('Encrypted private Gist backup saved.')
        })}>Back up token</button>
        <button disabled={busy || !status?.hasGitHub || !status?.hasBackup || passphrase.length < 10} onClick={() => void run(async () => {
          await HybridAuth.restoreToken({ passphrase }); setMessage('Token restored and validated.')
        })}>Restore token</button>
      </div>
      <p role="status">{message}</p>
    </section>
  )
}
