import { Alert, Button, Col, Empty, Row, Space, Typography, message } from 'antd'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { listAccounts } from '@/api/accounts'
import { listCategories } from '@/api/categories'
import {
  cancelReceiptJob,
  commitReceiptJob,
  getReceiptJob,
  patchReceiptItem,
  uploadReceipts,
} from '@/api/receipts'
import { ReceiptDraftForm } from '@/components/receipts/ReceiptDraftForm'
import { ReceiptThumbList } from '@/components/receipts/ReceiptThumbList'
import { ReceiptUploader } from '@/components/receipts/ReceiptUploader'
import { commitableItemIds } from '@/components/receipts/selection'
import type { PatchReceiptItemRequest } from '@/types/receipt'

interface ApiErrorBody {
  error?: string
  message?: string
}

function readApiError(err: unknown): ApiErrorBody | undefined {
  return (err as { response?: { data?: ApiErrorBody } })?.response?.data
}

export function ReceiptsPage() {
  const [params, setParams] = useSearchParams()
  const jobIdParam = params.get('jobId')
  const jobId = jobIdParam ? Number(jobIdParam) : null
  const navigate = useNavigate()
  const qc = useQueryClient()

  const jobQ = useQuery({
    queryKey: ['receipt-job', jobId],
    queryFn: () => getReceiptJob(jobId as number),
    enabled: jobId != null,
    retry: false,
  })
  const accountsQ = useQuery({ queryKey: ['accounts'], queryFn: listAccounts })
  const categoriesQ = useQuery({ queryKey: ['categories'], queryFn: listCategories })

  const upload = useMutation({
    mutationFn: uploadReceipts,
    onError: (err) => message.error(readApiError(err)?.message ?? '上傳失敗'),
  })
  const patch = useMutation({
    mutationFn: (args: { itemId: number; body: PatchReceiptItemRequest }) =>
      patchReceiptItem(jobId as number, args.itemId, args.body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['receipt-job', jobId] }),
    onError: (err) => message.error(readApiError(err)?.message ?? '儲存失敗'),
  })
  const commit = useMutation({
    mutationFn: (itemIds: number[]) => commitReceiptJob(jobId as number, itemIds),
    onError: (err) => message.error(readApiError(err)?.message ?? '匯入失敗'),
  })
  const cancel = useMutation({
    mutationFn: (id: number) => cancelReceiptJob(id),
    onError: (err) => message.error(readApiError(err)?.message ?? '取消失敗'),
  })

  const [selectedItemId, setSelectedItemId] = useState<number | null>(null)

  useEffect(() => {
    if (jobQ.data && jobQ.data.items.length > 0 && selectedItemId == null) {
      // eslint-disable-next-line react-hooks/set-state-in-effect -- one-shot init when async job arrives
      setSelectedItemId(jobQ.data.items[0].id)
    }
  }, [jobQ.data, selectedItemId])

  const items = useMemo(() => jobQ.data?.items ?? [], [jobQ.data])
  const selectedItem = useMemo(
    () => items.find((i) => i.id === selectedItemId),
    [items, selectedItemId],
  )
  const commitableIds = useMemo(() => commitableItemIds(items), [items])

  const handleUpload = async (files: File[]) => {
    const job = await upload.mutateAsync(files)
    setSelectedItemId(null)
    setParams({ jobId: String(job.id) })
  }

  const handleSave = async (body: PatchReceiptItemRequest) => {
    if (!selectedItem) return
    await patch.mutateAsync({ itemId: selectedItem.id, body })
    message.success('已儲存')
  }

  const handleCommit = async () => {
    if (commitableIds.length === 0) {
      message.warning('沒有可匯入的列（請補完帳戶）')
      return
    }
    const res = await commit.mutateAsync(commitableIds)
    message.success(`已新增 ${res.committedCount} 筆交易`)
    qc.invalidateQueries({ queryKey: ['transactions'] })
    qc.invalidateQueries({ queryKey: ['accounts'] })
    setParams({})
    navigate('/transactions')
  }

  const handleCancel = async () => {
    if (jobId == null) return
    await cancel.mutateAsync(jobId)
    setParams({})
    setSelectedItemId(null)
    message.info('已取消')
  }

  if (jobQ.isError) {
    const apiError = readApiError(jobQ.error)?.error
    if (apiError === 'job_expired') {
      return (
        <Alert
          type="warning"
          showIcon
          message="預覽已過期（24h），請重新上傳"
          action={<Button size="small" onClick={() => setParams({})}>重新上傳</Button>}
        />
      )
    }
    return <Alert type="error" showIcon message="載入失敗" />
  }

  if (jobId == null) {
    if (accountsQ.isSuccess && (accountsQ.data?.accounts?.length ?? 0) === 0) {
      return (
        <Alert
          type="warning"
          showIcon
          message="請先建立至少一個帳戶"
          description={<Link to="/accounts">前往帳戶頁</Link>}
        />
      )
    }
    return <ReceiptUploader onSubmit={handleUpload} submitting={upload.isPending} />
  }

  return (
    <div>
      <Typography.Title level={4}>
        預覽 #{jobId} — OK {jobQ.data?.okCount ?? 0} / ERROR {jobQ.data?.errorCount ?? 0}
      </Typography.Title>
      <Row gutter={16}>
        <Col span={8}>
          <ReceiptThumbList
            items={items}
            selectedId={selectedItemId}
            onSelect={setSelectedItemId}
          />
        </Col>
        <Col span={16}>
          {selectedItem ? (
            <ReceiptDraftForm
              item={selectedItem}
              accounts={accountsQ.data?.accounts ?? []}
              categories={categoriesQ.data ?? []}
              saving={patch.isPending}
              onSave={handleSave}
            />
          ) : (
            <Empty />
          )}
        </Col>
      </Row>
      <div style={{ position: 'sticky', bottom: 0, padding: 12, background: '#fff', textAlign: 'right' }}>
        <Space>
          <span data-testid="receipt-commitable-count">已可匯入 {commitableIds.length} 張</span>
          <Button onClick={handleCancel} danger loading={cancel.isPending}>取消整批</Button>
          <Button
            type="primary"
            onClick={handleCommit}
            loading={commit.isPending}
            disabled={commitableIds.length === 0}
            data-testid="receipt-commit-button"
          >
            確認匯入
          </Button>
        </Space>
      </div>
    </div>
  )
}
