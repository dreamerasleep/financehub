import { describe, it, expect } from 'vitest'
import { formatBalanceInTwd, formatTotalTwd, computeStaleLevel } from './exchangeRate'

describe('formatBalanceInTwd', () => {
  it('returns 無匯率 for null', () => {
    expect(formatBalanceInTwd(null)).toBe('無匯率')
  })
  it('formats value with ≈ prefix and TWD currency, no decimals', () => {
    const s = formatBalanceInTwd(91500)
    expect(s.startsWith('≈')).toBe(true)
    expect(s).toContain('91,500')
    expect(s).not.toContain('.00')
  })
})

describe('formatTotalTwd', () => {
  it('returns em-dash for null', () => {
    expect(formatTotalTwd(null)).toBe('—')
  })
  it('formats numeric total with currency', () => {
    const s = formatTotalTwd(1234567)
    expect(s).toContain('1,234,567')
  })
})

describe('computeStaleLevel', () => {
  it('null → empty', () => { expect(computeStaleLevel(null)).toBe('empty') })
  it('0 → ok', () => { expect(computeStaleLevel(0)).toBe('ok') })
  it('2 → ok', () => { expect(computeStaleLevel(2)).toBe('ok') })
  it('3 → warn', () => { expect(computeStaleLevel(3)).toBe('warn') })
  it('6 → warn', () => { expect(computeStaleLevel(6)).toBe('warn') })
  it('7 → error', () => { expect(computeStaleLevel(7)).toBe('error') })
  it('42 → error', () => { expect(computeStaleLevel(42)).toBe('error') })
})
