import { Badge, List } from 'antd'
import type { ReceiptJobItem, ReceiptItemStatus } from '@/types/receipt'

interface Props {
  items: ReceiptJobItem[]
  selectedId: number | null
  onSelect: (id: number) => void
}

const STATUS_COLOR: Record<ReceiptItemStatus, 'success' | 'error' | 'processing'> = {
  OK: 'success',
  ERROR: 'error',
  COMMITTED: 'processing',
}

export function ReceiptThumbList({ items, selectedId, onSelect }: Props) {
  return (
    <List
      dataSource={items}
      data-testid="receipt-thumb-list"
      renderItem={(item) => (
        <List.Item
          data-testid={`receipt-thumb-${item.id}`}
          onClick={() => onSelect(item.id)}
          style={{
            cursor: 'pointer',
            background: selectedId === item.id ? '#e6f4ff' : undefined,
            padding: 8,
          }}
        >
          <div style={{ display: 'flex', gap: 8, width: '100%', alignItems: 'center' }}>
            <Badge status={STATUS_COLOR[item.status]} text={item.status} />
            <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis' }}>
              {item.filename}
            </span>
          </div>
        </List.Item>
      )}
    />
  )
}
