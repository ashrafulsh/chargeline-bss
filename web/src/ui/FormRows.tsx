import { Button, Form } from 'antd'
import { useRef, type ReactNode } from 'react'

interface FormRowsProps {
  name: string
  label: string
  add: string
  blank: object
  children: (index: number) => ReactNode
}

export function useFormValue<T>(path: (string | number)[]) {
  return Form.useWatch(path, { preserve: true }) as T | undefined
}

export function FormRows({ name, label, add, blank, children }: FormRowsProps) {
  const adding = useRef<HTMLButtonElement>(null)
  return (
    <Form.List name={name}>
      {(rows, { add: append, remove }) => (
        <>
          {rows.map((row, index) => (
            <div key={row.key} role="group" aria-label={`${label} ${String(index + 1)}`} className="cl-row">
              <div className="cl-row-head">
                {label} {index + 1}
                <Button
                  type="link"
                  aria-label={`Remove ${label.toLowerCase()} ${String(index + 1)}`}
                  onClick={() => {
                    remove(row.name)
                    adding.current?.focus()
                  }}
                >
                  Remove
                </Button>
              </div>
              {children(row.name)}
            </div>
          ))}
          <Button
            ref={adding}
            onClick={() => {
              append(blank)
            }}
          >
            {add}
          </Button>
        </>
      )}
    </Form.List>
  )
}
