import { apiClient } from './client'
import type { Holding, HoldingInput } from '@/types/holding'

export async function listHoldings(accountId: number): Promise<Holding[]> {
  const { data } = await apiClient.get<Holding[]>(`/api/v1/accounts/${accountId}/holdings`)
  return data
}

export async function createHolding(accountId: number, body: HoldingInput): Promise<Holding> {
  const { data } = await apiClient.post<Holding>(`/api/v1/accounts/${accountId}/holdings`, body)
  return data
}

export async function updateHolding(accountId: number, holdingId: number, body: HoldingInput): Promise<Holding> {
  const { data } = await apiClient.put<Holding>(
    `/api/v1/accounts/${accountId}/holdings/${holdingId}`,
    body,
  )
  return data
}

export async function deleteHolding(accountId: number, holdingId: number): Promise<void> {
  await apiClient.delete(`/api/v1/accounts/${accountId}/holdings/${holdingId}`)
}
