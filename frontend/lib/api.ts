import { FaultConfig } from './types'

const BASE = 'http://localhost:8080'

export async function createSession(agentId: string): Promise<{ sessionId: string; agentId: string; status: string }> {
  const res = await fetch(`${BASE}/api/sessions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ agentId }),
  })
  if (!res.ok) throw new Error(`createSession failed: ${res.status}`)
  return res.json()
}

export async function getFaultConfig(): Promise<FaultConfig> {
  const res = await fetch(`${BASE}/api/fault-config`)
  if (!res.ok) throw new Error(`getFaultConfig failed: ${res.status}`)
  return res.json()
}

export async function updateFaultConfig(config: FaultConfig): Promise<FaultConfig> {
  const res = await fetch(`${BASE}/api/fault-config`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(config),
  })
  if (!res.ok) throw new Error(`updateFaultConfig failed: ${res.status}`)
  return res.json()
}
