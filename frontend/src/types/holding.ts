export interface Holding {
  id: number
  symbol: string
  quantity: number
  priceUsd: number | null
  valueUsd: number | null
  valueTwd: number | null
  createdAt: string
  updatedAt: string
}

export interface HoldingInput {
  symbol: string
  quantity: number
}
