import type { ReceiptJobItem } from '@/types/receipt'

export function isCommitable(item: ReceiptJobItem): boolean {
  return item.status === 'OK' && item.userAccountId != null
}

export function commitableItemIds(items: ReceiptJobItem[]): number[] {
  return items.filter(isCommitable).map((i) => i.id)
}

export function uncommittedItems(items: ReceiptJobItem[]): ReceiptJobItem[] {
  return items.filter((i) => i.status !== 'COMMITTED')
}
