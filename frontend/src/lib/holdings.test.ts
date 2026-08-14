import { describe, it, expect } from 'vitest'
import { formatHoldingValue } from './holdings'

describe('formatHoldingValue', () => {
  it('returns dash for null', () => {
    expect(formatHoldingValue(null)).toBe('—')
  })
  it('formats positive value with NT$ prefix', () => {
    expect(formatHoldingValue(57797)).toContain('57,797')
    expect(formatHoldingValue(57797)).toContain('NT$')
  })
  it('formats zero', () => {
    expect(formatHoldingValue(0)).toBe('NT$0')
  })
})
