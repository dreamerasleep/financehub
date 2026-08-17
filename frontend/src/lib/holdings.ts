export function formatHoldingValue(valueTwd: number | null): string {
  if (valueTwd == null) return '—'
  return `NT$${valueTwd.toLocaleString(undefined, { minimumFractionDigits: 0, maximumFractionDigits: 0 })}`
}
