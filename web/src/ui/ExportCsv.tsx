import { Button } from 'antd'
import { useState } from 'react'
import { asFailure } from './failure'

function save(content: Blob, file: string) {
  const address = URL.createObjectURL(content)
  Object.assign(document.createElement('a'), { href: address, download: file }).click()
  URL.revokeObjectURL(address)
}

export function ExportCsv({ file, load }: { file: string; load: () => Promise<Blob> }) {
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<string>()
  const run = async () => {
    setRunning(true)
    setFailure(undefined)
    try {
      save(await load(), file)
    } catch (thrown) {
      setFailure(asFailure(thrown).message)
    } finally {
      setRunning(false)
    }
  }
  return (
    <>
      {failure ? (
        <span role="alert" className="cl-danger">
          Nothing was exported. {failure}
        </span>
      ) : null}
      <Button loading={running} onClick={() => void run()}>
        Export CSV
      </Button>
    </>
  )
}
