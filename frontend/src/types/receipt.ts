export type ReceiptJobStatus = 'PENDING' | 'COMMITTED' | 'CANCELLED' | 'EXPIRED'
export type ReceiptItemStatus = 'OK' | 'ERROR' | 'COMMITTED'

export interface ReceiptJobItem {
  id: number
  itemIndex: number
  filename: string
  mimeType: string
  status: ReceiptItemStatus
  errorMessage: string | null
  parsedAmount: string | null
  parsedDate: string | null
  parsedMerchant: string | null
  userAccountId: number | null
  userCategoryId: number | null
  userNote: string | null
  committedTxnId: number | null
}

export interface ReceiptJob {
  id: number
  status: ReceiptJobStatus
  itemCount: number
  okCount: number
  errorCount: number
  createdAt: string
  committedAt: string | null
  expiresAt: string
  items: ReceiptJobItem[]
}

export interface PatchReceiptItemRequest {
  amount?: string
  date?: string
  merchant?: string
  accountId?: number
  categoryId?: number
  note?: string
  status?: 'OK'
}

export interface PatchReceiptItemResponse {
  job: ReceiptJob
  item: ReceiptJobItem
}

export interface CommitReceiptJobResponse {
  jobId: number
  committedCount: number
  transactionIds: number[]
}
