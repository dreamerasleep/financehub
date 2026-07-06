import { describe, expect, it } from 'vitest'
import { commitableItemIds, isCommitable, uncommittedItems } from '../selection'
import type { ReceiptJobItem } from '@/types/receipt'

const base: ReceiptJobItem = {
  id: 1,
  itemIndex: 0,
  filename: 'a.jpg',
  mimeType: 'image/jpeg',
  status: 'OK',
  errorMessage: null,
  parsedAmount: '100.00',
  parsedDate: '2026-06-24',
  parsedMerchant: 'X',
  userAccountId: 10,
  userCategoryId: null,
  userNote: null,
  committedTxnId: null,
}

describe('isCommitable', () => {
  it('returns true for OK with userAccountId', () => {
    expect(isCommitable(base)).toBe(true)
  })
  it('false when status is ERROR', () => {
    expect(isCommitable({ ...base, status: 'ERROR' })).toBe(false)
  })
  it('false when userAccountId is null', () => {
    expect(isCommitable({ ...base, userAccountId: null })).toBe(false)
  })
})

describe('commitableItemIds', () => {
  it('returns only commitable ids', () => {
    const items: ReceiptJobItem[] = [
      base,
      { ...base, id: 2, status: 'ERROR' },
      { ...base, id: 3, userAccountId: null },
      { ...base, id: 4 },
    ]
    expect(commitableItemIds(items)).toEqual([1, 4])
  })
})

describe('uncommittedItems', () => {
  it('filters out COMMITTED', () => {
    const items: ReceiptJobItem[] = [
      base,
      { ...base, id: 2, status: 'COMMITTED' },
    ]
    expect(uncommittedItems(items)).toHaveLength(1)
  })
})
