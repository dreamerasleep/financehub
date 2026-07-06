import { apiClient } from './client'
import type {
  CommitReceiptJobResponse,
  PatchReceiptItemRequest,
  PatchReceiptItemResponse,
  ReceiptJob,
} from '@/types/receipt'

export async function uploadReceipts(files: File[]): Promise<ReceiptJob> {
  const form = new FormData()
  files.forEach((f) => form.append('files', f))
  const { data } = await apiClient.post<ReceiptJob>('/api/v1/receipts', form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
  return data
}

export async function getReceiptJob(jobId: number): Promise<ReceiptJob> {
  const { data } = await apiClient.get<ReceiptJob>(`/api/v1/receipts/${jobId}`)
  return data
}

export async function patchReceiptItem(
  jobId: number,
  itemId: number,
  body: PatchReceiptItemRequest,
): Promise<PatchReceiptItemResponse> {
  const { data } = await apiClient.patch<PatchReceiptItemResponse>(
    `/api/v1/receipts/${jobId}/items/${itemId}`,
    body,
  )
  return data
}

export async function commitReceiptJob(
  jobId: number,
  itemIds?: number[],
): Promise<CommitReceiptJobResponse> {
  const { data } = await apiClient.post<CommitReceiptJobResponse>(
    `/api/v1/receipts/${jobId}/commit`,
    { itemIds: itemIds && itemIds.length > 0 ? itemIds : null },
  )
  return data
}

export async function cancelReceiptJob(jobId: number): Promise<void> {
  await apiClient.post(`/api/v1/receipts/${jobId}/cancel`)
}
