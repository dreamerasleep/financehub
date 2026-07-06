import { InboxOutlined } from '@ant-design/icons'
import { Button, Upload, message } from 'antd'
import type { RcFile, UploadFile } from 'antd/es/upload/interface'
import { useState } from 'react'

const MAX_FILES = 5
const MAX_TOTAL_BYTES = 15 * 1024 * 1024
const MAX_FILE_BYTES = 5 * 1024 * 1024
const ALLOWED = ['image/jpeg', 'image/png', 'image/webp', 'image/heic', 'image/heif']

interface Props {
  onSubmit: (files: File[]) => Promise<void>
  submitting: boolean
}

export function ReceiptUploader({ onSubmit, submitting }: Props) {
  const [fileList, setFileList] = useState<UploadFile[]>([])

  const beforeUpload = (file: RcFile) => {
    if (!ALLOWED.includes(file.type)) {
      message.error(`不支援的格式：${file.type || '未知'}`)
      return Upload.LIST_IGNORE
    }
    if (file.size > MAX_FILE_BYTES) {
      message.error(`${file.name} 超過 5MB`)
      return Upload.LIST_IGNORE
    }
    return false
  }

  const onChange = (info: { fileList: UploadFile[] }) => {
    let next = info.fileList
    if (next.length > MAX_FILES) {
      message.error(`最多 ${MAX_FILES} 張，已截斷`)
      next = next.slice(0, MAX_FILES)
    }
    const total = next.reduce((s, f) => s + (f.size ?? 0), 0)
    if (total > MAX_TOTAL_BYTES) {
      message.error('合計超過 15MB，請移除部分檔案')
      next = next.slice(0, -1)
    }
    setFileList(next)
  }

  const submit = async () => {
    const real = fileList
      .map((f) => f.originFileObj as File | undefined)
      .filter((f): f is File => !!f)
    if (real.length === 0) return
    await onSubmit(real)
    setFileList([])
  }

  return (
    <div data-testid="receipt-uploader">
      <Upload.Dragger
        multiple
        accept="image/*"
        beforeUpload={beforeUpload}
        onChange={onChange}
        fileList={fileList}
        disabled={submitting}
      >
        <p className="ant-upload-drag-icon"><InboxOutlined /></p>
        <p>點此或拖放收據圖檔（最多 5 張，每張 ≤5MB，合計 ≤15MB）</p>
      </Upload.Dragger>
      <div style={{ marginTop: 12, textAlign: 'right' }}>
        <Button
          type="primary"
          loading={submitting}
          disabled={fileList.length === 0}
          onClick={submit}
          data-testid="receipt-uploader-submit"
        >
          OCR 辨識
        </Button>
      </div>
    </div>
  )
}
