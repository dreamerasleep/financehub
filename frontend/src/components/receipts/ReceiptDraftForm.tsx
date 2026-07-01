import { Alert, Button, DatePicker, Form, Input, InputNumber, Select } from 'antd'
import dayjs from 'dayjs'
import { useEffect } from 'react'
import type { Account } from '@/types/account'
import type { Category } from '@/types/category'
import type { PatchReceiptItemRequest, ReceiptJobItem } from '@/types/receipt'

interface Props {
  item: ReceiptJobItem
  accounts: Account[]
  categories: Category[]
  saving: boolean
  onSave: (body: PatchReceiptItemRequest) => Promise<void>
}

const ERROR_LABELS: Record<string, string> = {
  unreadable_image: '無法辨識，請手動輸入',
  heic_decode_failed: '無法處理此 HEIC 檔，請改用 JPEG/PNG',
  no_amount: 'OCR 找不到金額',
  no_date: 'OCR 找不到日期',
  no_merchant: 'OCR 找不到商家',
  amount_parse_failed: '金額格式錯誤',
  date_parse_failed: '日期格式錯誤',
  ocr_unavailable: 'OCR 服務暫時不可用',
}

export function ReceiptDraftForm({ item, accounts, categories, saving, onSave }: Props) {
  const [form] = Form.useForm()

  useEffect(() => {
    form.setFieldsValue({
      amount: item.parsedAmount ? Number(item.parsedAmount) : undefined,
      date: item.parsedDate ? dayjs(item.parsedDate) : undefined,
      merchant: item.parsedMerchant ?? '',
      accountId: item.userAccountId ?? undefined,
      categoryId: item.userCategoryId ?? undefined,
      note: item.userNote ?? item.parsedMerchant ?? '',
    })
  }, [item, form])

  const submit = async () => {
    const values = await form.validateFields()
    const body: PatchReceiptItemRequest = {
      amount: values.amount != null ? String(values.amount) : undefined,
      date: values.date ? values.date.format('YYYY-MM-DD') : undefined,
      merchant: values.merchant || undefined,
      accountId: values.accountId,
      categoryId: values.categoryId,
      note: values.note || undefined,
    }
    if (item.status === 'ERROR') body.status = 'OK'
    await onSave(body)
  }

  return (
    <div data-testid={`receipt-draft-form-${item.id}`}>
      {item.status === 'ERROR' && (
        <Alert
          type="warning"
          showIcon
          message={ERROR_LABELS[item.errorMessage ?? ''] ?? item.errorMessage ?? '請手動輸入'}
          style={{ marginBottom: 12 }}
        />
      )}
      <Form form={form} layout="vertical">
        <Form.Item name="amount" label="金額" rules={[{ required: true, message: '必填' }]}>
          <InputNumber min={0} precision={2} style={{ width: '100%' }} />
        </Form.Item>
        <Form.Item name="date" label="日期" rules={[{ required: true, message: '必填' }]}>
          <DatePicker style={{ width: '100%' }} />
        </Form.Item>
        <Form.Item name="merchant" label="商家">
          <Input />
        </Form.Item>
        <Form.Item name="accountId" label="帳戶" rules={[{ required: true, message: '必填' }]}>
          <Select
            placeholder="選擇帳戶"
            options={accounts.map((a) => ({ value: a.id, label: a.name }))}
          />
        </Form.Item>
        <Form.Item
          name="categoryId"
          label="分類（可選，未指定支出將歸入「其他支出」）"
        >
          <Select
            allowClear
            placeholder="選擇分類"
            options={categories.map((c) => ({ value: c.id, label: c.name }))}
          />
        </Form.Item>
        <Form.Item name="note" label="備註">
          <Input maxLength={255} />
        </Form.Item>
        <Button
          type="primary"
          onClick={submit}
          loading={saving}
          data-testid={`receipt-draft-save-${item.id}`}
        >
          儲存
        </Button>
      </Form>
    </div>
  )
}
