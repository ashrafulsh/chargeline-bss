import { Button, Input, Modal } from 'antd'
import { useId, useState, type ReactNode } from 'react'
import { asFailure, type Failure } from './failure'
import { focus } from './focus'

const MOST_FAULTS = 20

interface ConfirmActionProps {
  action: string
  object: string
  name?: string
  effect: string | ((close: () => void) => ReactNode)
  askReason?: boolean
  safe?: boolean
  blocked?: boolean
  disabled?: boolean
  keep?: string
  focused?: boolean
  onClosed?: () => void
  onConfirm: (reason: string) => Promise<unknown>
}

export function ConfirmAction(props: ConfirmActionProps) {
  const {
    action,
    object,
    name,
    effect,
    askReason = false,
    safe = false,
    blocked = false,
    disabled = false,
    keep = 'Keep it',
    focused = false,
    onClosed,
    onConfirm,
  } = props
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
        {...(focused ? { ref: focus } : {})}
        danger={!safe}
        disabled={disabled}
        {...(name ? { 'aria-label': name } : {})}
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
        okButtonProps={{ danger: !safe, loading: running, disabled: blocked || (askReason && !reason.trim()) }}
        cancelText={keep}
        {...(onClosed ? { afterClose: onClosed } : {})}
        cancelButtonProps={{ disabled: running }}
        mask={{ closable: false }}
      >
        {typeof effect === 'string' ? <p>{effect}</p> : effect(close)}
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
          <div role="alert">
            <p className="cl-danger">{failure.message}</p>
            {failure.faults?.length ? (
              <ul>
                {failure.faults.slice(0, MOST_FAULTS).map(({ pointer, detail }) => (
                  <li key={`${pointer} ${detail}`}>{detail}</li>
                ))}
              </ul>
            ) : null}
            {(failure.faults?.length ?? 0) > MOST_FAULTS ? <p>{`These are the first ${String(MOST_FAULTS)}, there are more.`}</p> : null}
          </div>
        ) : null}
      </Modal>
    </>
  )
}
