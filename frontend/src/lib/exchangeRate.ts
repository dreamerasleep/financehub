export type StaleLevel = 'empty' | 'ok' | 'warn' | 'error'

const TWD_FORMATTER = new Intl.NumberFormat('zh-TW', {
  style: 'currency',
  currency: 'TWD',
  maximumFractionDigits: 0,
})

export function formatBalanceInTwd(value: number | null): string {
  if (value == null) return '無匯率'
  return `≈ ${TWD_FORMATTER.format(value)}`
}

export function formatTotalTwd(value: number | null): string {
  if (value == null) return '—'
  return TWD_FORMATTER.format(value)
}

export function computeStaleLevel(days: number | null): StaleLevel {
  if (days == null) return 'empty'
  if (days >= 7) return 'error'
  if (days >= 3) return 'warn'
  return 'ok'
}
