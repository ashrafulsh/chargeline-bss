import { CheckOutlined, CopyOutlined } from '@ant-design/icons'
import { Button } from 'antd'
import { useEffect, useState } from 'react'

const HEAD = 8
const TAIL = 4
const READABLE = 20

export function shortId(id: string) {
  return id.length > READABLE ? `${id.slice(0, HEAD)}…${id.slice(-TAIL)}` : id
}

export function IdText({ id }: { id: string }) {
  const [answer, setAnswer] = useState<'copied' | 'refused'>()
  useEffect(() => {
    if (answer !== 'copied') return
    const timer = setTimeout(() => {
      setAnswer(undefined)
    }, 2000)
    return () => {
      clearTimeout(timer)
    }
  }, [answer])

  async function copy() {
    try {
      await navigator.clipboard.writeText(id)
      setAnswer('copied')
    } catch {
      setAnswer('refused')
    }
  }

  return (
    <span className="cl-id">
      <span
        className="cl-figures"
        title={id}
        onCopy={(event) => {
          event.clipboardData.setData('text/plain', id)
          event.preventDefault()
        }}
      >
        {answer === 'refused' ? id : shortId(id)}
      </span>
      <Button
        type="text"
        size="small"
        aria-label={`Copy ${id}`}
        icon={answer === 'copied' ? <CheckOutlined aria-hidden /> : <CopyOutlined aria-hidden />}
        onClick={() => void copy()}
      />
      <span role="status" className="cl-unseen">
        {answer === 'copied' ? 'Copied' : answer === 'refused' ? 'The browser does not allow copying. Mark the text instead.' : ''}
      </span>
    </span>
  )
}
