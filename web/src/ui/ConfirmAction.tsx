import { Button, Input, Modal } from 'antd'
import { useId, useState } from 'react'
import { asFailure, type Failure } from './failure'

interface ConfirmActionProps {
  action: string
  object: string
  effect: string
  askReason?: boolean
  onConfirm: (reason: string) => Promise<unknown>
}

export function ConfirmAction({ action, object, effect, askReason = false, onConfirm }: ConfirmActionProps) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<Failure>()
  const reasonId = useId()

  function close() {
    if (running) return
    setOpen(false)
    setReason('')
    setFailure(undefined)
  }

  async function confirm() {
    if (running) return
    setRunning(true)
    setFailure(undefined)
    try {
      await onConfirm(reason.trim())
      setOpen(false)
      setReason('')
    } catch (thrown) {
      setFailure(asFailure(thrown))
    } finally {
      setRunning(false)
    }
  }

  return (
    <>
      <Button
        danger
        onClick={() => {
          setOpen(true)
        }}
      >
        {action}
      </Button>
      <Modal
        title={`${action}: ${object}`}
        open={open}
        onCancel={close}
        onOk={() => void confirm()}
        okText={action}
        okButtonProps={{ danger: true, loading: running, disabled: askReason && !reason.trim() }}
        cancelText="Keep it"
        cancelButtonProps={{ disabled: running }}
        mask={{ closable: false }}
      >
        <p>{effect}</p>
        {askReason ? (
          <div className="cl-field">
            <label htmlFor={reasonId}>Reason, kept with the change</label>
            <Input.TextArea
              id={reasonId}
              rows={2}
              maxLength={500}
              value={reason}
              onChange={(event) => {
                setReason(event.target.value)
              }}
            />
          </div>
        ) : null}
        {failure ? (
          <p role="alert" className="cl-danger">
            {failure.message}
          </p>
        ) : null}
      </Modal>
    </>
  )
}
