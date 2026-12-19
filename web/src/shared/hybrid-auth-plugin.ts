import { registerPlugin } from '@capacitor/core'

export type HybridTokenStatus = {
  hasToken: boolean
  updatedAt: number
  hasGitHub: boolean
  hasBackup: boolean
}

export type DeviceFlowStart = {
  deviceCode: string
  userCode: string
  verificationUri: string
  interval: number
  expiresIn: number
}

export type HybridAuthPlugin = {
  getTokenStatus(): Promise<HybridTokenStatus>
  saveToken(options: { token: string }): Promise<{ saved: boolean; updatedAt: number }>
  clearToken(): Promise<void>
  startGitHubDeviceFlow(): Promise<DeviceFlowStart>
  pollGitHubDeviceFlow(options: { deviceCode: string }): Promise<{ authorized: boolean; error?: string }>
  backupToken(options: { passphrase: string }): Promise<{ saved: boolean; gistId: string }>
  restoreToken(options: { passphrase: string }): Promise<{ restored: boolean; updatedAt: number }>
}

export const HybridAuth = registerPlugin<HybridAuthPlugin>('DeepSeekHybridAuth')

export const hasHybridAuth = (): boolean =>
  typeof window !== 'undefined' && !!(window as Window & { Capacitor?: unknown }).Capacitor
