import { Modal } from 'antd'
import { useBlocker, type Location } from 'react-router'

export function LeaveGuard({ staysOn }: { staysOn: (next: Location) => boolean }) {
  const blocker = useBlocker(({ nextLocation }) => !staysOn(nextLocation))
  return (
    <Modal
      open={blocker.state === 'blocked'}
      title="Leave without saving?"
      okText="Leave"
      okButtonProps={{ danger: true }}
      cancelText="Stay here"
      onOk={() => blocker.proceed?.()}
      onCancel={() => blocker.reset?.()}
      mask={{ closable: false }}
    >
      <p>What you typed since the last save is lost.</p>
    </Modal>
  )
}
