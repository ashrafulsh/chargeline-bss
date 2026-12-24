import { WarningOutlined } from '@ant-design/icons'
import { Button, Form } from 'antd'
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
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
  wide?: boolean
  beside?: (state: { changed: boolean; goTo: (pointer: string) => void }) => ReactNode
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

interface FormFieldProps {
  name: string | (string | number)[]
  label: string
  check?: Check
  hint?: ReactNode
  tick?: boolean
  children: ReactNode
}

export function FormField({ name, label, check, hint, tick = false, children }: FormFieldProps) {
  const validator = (_rule: unknown, value: unknown) => {
    const fault = check?.(value)
    return fault ? Promise.reject(new Error(fault)) : Promise.resolve()
  }
  return (
    <Form.Item name={name} label={label} rules={[{ validator }]} extra={hint} {...(tick ? { valuePropName: 'checked' } : {})}>
      {children}
    </Form.Item>
  )
}

function isSame(one: unknown, other: unknown) {
  return JSON.stringify(one) === JSON.stringify(other)
}

export function FormPage<V extends object>(props: FormPageProps<V>) {
  const { submit, saved, initial, clearAfterSave = false, onSave, onLoadNewer, failureTitle = 'Not saved', wide = false, beside, children } = props
  const [form] = Form.useForm<Values>()
  const busy = useRef(false)
  const [phase, setPhase] = useState<'open' | 'saving' | 'saved'>('open')
  const [changed, setChanged] = useState(false)
  const [failure, setFailure] = useState<Failure>()
  const known = JSON.stringify(initial)

  const shown = useRef(known)
  const sent = useRef<Values>(undefined)

  const fill = useCallback(
    (newer: Values, typedSince: string[] = []) => {
      const empty = Object.fromEntries(Object.keys(form.getFieldsValue()).map((name) => [name, undefined]))
      form.setFieldsValue(Object.fromEntries(Object.entries({ ...empty, ...newer }).filter(([name]) => !typedSince.includes(name))))
    },
    [form],
  )

  useEffect(() => {
    if (phase === 'saving') return
    const before = sent.current
    sent.current = undefined
    if (!known || known === shown.current || (changed && !before)) return
    const now = form.getFieldsValue()
    fill(JSON.parse(known) as Values, before && changed ? Object.keys(now).filter((name) => !isSame(now[name], before[name])) : [])
    shown.current = known
  }, [form, fill, known, phase, changed])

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
    if (known !== shown.current) {
      setFailure({ status: NEWER_EXISTS, message: 'Your text is still here and was not saved.' })
      return
    }
    busy.current = true
    sent.current = values
    const unsaved = changed
    setChanged(false)
    setPhase('saving')
    setFailure(undefined)
    try {
      await onSave(values as V)
      if (clearAfterSave && isSame(form.getFieldsValue(), values)) form.resetFields()
      setPhase('saved')
    } catch (thrown) {
      sent.current = undefined
      setPhase('open')
      setChanged((typed) => typed || unsaved)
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
      fill(newer)
      shown.current = JSON.stringify(newer)
      setChanged(false)
      setFailure(undefined)
    } catch (thrown) {
      setFailure({ status: NEWER_EXISTS, message: asFailure(thrown).message })
    } finally {
      busy.current = false
    }
  }

  return (
    <Form
      className={wide ? 'cl-form cl-form-wide' : 'cl-form'}
      form={form}
      layout="vertical"
      requiredMark={false}
      initialValues={initial}
      scrollToFirstError={NEAREST}
      onFinish={(values) => void save(values)}
      onValuesChange={() => {
        setChanged(true)
        setPhase((before) => (before === 'saved' ? 'open' : before))
      }}
    >
      {failure ? (
        <div role="alert" className="cl-form-failure">
          <p className="cl-state-title cl-danger">
            <WarningOutlined aria-hidden /> {failure.status === NEWER_EXISTS ? 'Somebody changed this in the meantime' : failureTitle}
          </p>
          <p>{failure.message}</p>
          {failure.status === NEWER_EXISTS && onLoadNewer ? <Button onClick={() => void loadNewer(onLoadNewer)}>Load the newer version</Button> : null}
        </div>
      ) : null}
      {children}
      <div className="cl-form-end">
        <Button type="primary" htmlType="submit" loading={phase === 'saving'}>
          {submit}
        </Button>
        {beside?.({
          changed: changed || phase === 'saving',
          goTo: (pointer) => {
            form.scrollToField(pathOf(pointer), NEAREST)
          },
        })}
        <span role="status">{phase === 'saved' ? saved : ''}</span>
      </div>
    </Form>
  )
}
