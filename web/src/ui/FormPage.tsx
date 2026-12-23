import { WarningOutlined } from '@ant-design/icons'
import { Button, Form } from 'antd'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { asFailure, type Failure } from './failure'

type Values = Record<string, unknown>
type Check = (value: unknown) => string | undefined

interface FormPageProps<V extends object> {
  submit: string
  saved: string
  initial?: Partial<V>
  clearAfterSave?: boolean
  onSave: (values: V) => Promise<unknown>
  onLoadNewer?: () => Promise<Partial<V>>
  failureTitle?: string
  children: ReactNode
}

const NEWER_EXISTS = 412
const NEAREST = { focus: true, block: 'nearest', scrollMode: 'if-needed' } as const

function pathOf(pointer: string) {
  return pointer
    .replace(/^#?\//, '')
    .split('/')
    .map((part) => part.replaceAll('~1', '/').replaceAll('~0', '~'))
    .map((part) => (/^\d+$/.test(part) ? Number(part) : part))
}

export function FormField({ name, label, check, children }: { name: string; label: string; check?: Check; children: ReactNode }) {
  const validator = (_rule: unknown, value: unknown) => {
    const fault = check?.(value)
    return fault ? Promise.reject(new Error(fault)) : Promise.resolve()
  }
  return (
    <Form.Item name={name} label={label} rules={[{ validator }]}>
      {children}
    </Form.Item>
  )
}

export function FormPage<V extends object>(props: FormPageProps<V>) {
  const { submit, saved, initial, clearAfterSave = false, onSave, onLoadNewer, failureTitle = 'Not saved', children } = props
  const [form] = Form.useForm<Values>()
  const busy = useRef(false)
  const [phase, setPhase] = useState<'open' | 'saving' | 'saved'>('open')
  const [failure, setFailure] = useState<Failure>()
  const known = JSON.stringify(initial)

  useEffect(() => {
    if (known) form.setFieldsValue(JSON.parse(known) as Values)
  }, [form, known])

  function showFaults(refused: Failure) {
    const faults = (refused.faults ?? []).map(({ pointer, detail }) => ({ name: pathOf(pointer), errors: [detail] }))
    const shown = faults.filter(({ name }) => form.getFieldInstance(name) !== undefined)
    form.setFields(shown)
    const [first] = shown
    if (first) form.scrollToField(first.name, NEAREST)
    const unknown = faults.filter((fault) => !shown.includes(fault)).flatMap(({ errors }) => errors)
    setFailure({ ...refused, message: [refused.message, ...unknown].join(' ') })
  }

  async function save(values: Values) {
    if (busy.current) return
    busy.current = true
    setPhase('saving')
    setFailure(undefined)
    try {
      await onSave(values as V)
      if (clearAfterSave && JSON.stringify(form.getFieldsValue()) === JSON.stringify(values)) form.resetFields()
      setPhase('saved')
    } catch (thrown) {
      setPhase('open')
      const { message, status, traceId, faults } = asFailure(thrown)
      showFaults({ message, status, traceId, faults })
    } finally {
      busy.current = false
    }
  }

  async function loadNewer(load: () => Promise<Partial<V>>) {
    if (busy.current) return
    busy.current = true
    try {
      const newer = (await load()) as Values
      const empty = Object.fromEntries(Object.keys(form.getFieldsValue()).map((name) => [name, undefined]))
      form.setFieldsValue({ ...empty, ...newer })
      setFailure(undefined)
    } catch (thrown) {
      setFailure({ status: NEWER_EXISTS, message: asFailure(thrown).message })
    } finally {
      busy.current = false
    }
  }

  return (
    <Form
      className="cl-form"
      form={form}
      layout="vertical"
      requiredMark={false}
      initialValues={initial}
      scrollToFirstError={NEAREST}
      onFinish={(values) => void save(values)}
      onValuesChange={() => {
        setPhase((before) => (before === 'saved' ? 'open' : before))
      }}
    >
      {failure ? (
        <div role="alert" className="cl-form-failure">
          <p className="cl-state-title cl-danger">
            <WarningOutlined aria-hidden /> {failure.status === NEWER_EXISTS ? 'Somebody changed this in the meantime' : failureTitle}
          </p>
          <p>{failure.message}</p>
          {failure.status === NEWER_EXISTS && onLoadNewer ? (
            <Button onClick={() => void loadNewer(onLoadNewer)}>Load the newer version</Button>
          ) : null}
        </div>
      ) : null}
      {children}
      <div className="cl-form-end">
        <Button type="primary" htmlType="submit" loading={phase === 'saving'}>
          {submit}
        </Button>
        <span role="status">{phase === 'saved' ? saved : ''}</span>
      </div>
    </Form>
  )
}
