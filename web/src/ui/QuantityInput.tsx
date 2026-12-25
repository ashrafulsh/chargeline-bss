import { Input, Select, Space, type InputRef } from 'antd'
import { useState, type Ref } from 'react'

export type Measure = 'BYTE' | 'SECOND' | 'MESSAGE'

interface QuantityInputProps {
  label: string
  measure: Measure
  id?: string
  value?: number | null
  onChange?: (units: number | undefined) => void
  ref?: Ref<InputRef>
}

const UNITS: Record<Measure, { name: string; size: number }[]> = {
  BYTE: [
    { name: 'GiB', size: 1024 ** 3 },
    { name: 'MiB', size: 1024 ** 2 },
    { name: 'KiB', size: 1024 },
    { name: 'B', size: 1 },
  ],
  SECOND: [
    { name: 'min', size: 60 },
    { name: 's', size: 1 },
  ],
  MESSAGE: [{ name: 'messages', size: 1 }],
}

function fittingUnit(units: number, measure: Measure) {
  const [smallest = { name: '', size: 1 }] = UNITS[measure].slice(-1)
  return UNITS[measure].find(({ size }) => units > 0 && units % size === 0) ?? smallest
}

function written(units: number | null | undefined, size: number) {
  return units === undefined || units === null || Number.isNaN(units) ? '' : String(units / size)
}

function read(text: string, size: number) {
  if (!text.trim()) return undefined
  const units = /^\d+(\.\d+)?$/.test(text.trim()) ? Number(text) * size : NaN
  const whole = Math.round(units)
  return Number.isSafeInteger(whole) && Math.abs(units - whole) <= whole * Number.EPSILON ? whole : NaN
}

export function quantityText(units: number, measure: Measure, count: (value: number) => string = String) {
  const { name, size } = fittingUnit(units, measure)
  return `${count(units / size)} ${measure === 'MESSAGE' && units === 1 ? 'message' : name}`
}

export function aboutText(units: number, measure: Measure, count: (value: number) => string) {
  const size = Math.abs(units)
  const unit = UNITS[measure].find((one) => size >= one.size)
  return unit ? `${count(units / unit.size)} ${measure === 'MESSAGE' && size === 1 ? 'message' : unit.name}` : quantityText(units, measure, count)
}

export function QuantityInput({ label, measure, id, value, onChange, ref, ...described }: QuantityInputProps) {
  const [unit, setUnit] = useState(() => fittingUnit(value ?? 0, measure))
  const [text, setText] = useState(() => written(value, unit.size))
  const [seen, setSeen] = useState({ value, measure })
  if (!Object.is(value, seen.value) || measure !== seen.measure) {
    setSeen({ value, measure })
    const known = UNITS[measure].includes(unit)
    if (!known || !Object.is(value, read(text, unit.size))) {
      const fitting = fittingUnit(value ?? 0, measure)
      setUnit(fitting)
      setText(written(value, fitting.size))
    }
  }
  const change = (typed: string, size: number) => {
    onChange?.(read(typed, size))
  }
  const oneUnit = UNITS[measure].length === 1
  const input = (
    <Input
      {...described}
      {...(id === undefined ? {} : { id })}
      {...(ref ? { ref } : {})}
      inputMode="decimal"
      value={text}
      suffix={oneUnit ? unit.name : null}
      onChange={(event) => {
        setText(event.target.value)
        change(event.target.value, unit.size)
      }}
    />
  )
  if (oneUnit) return input
  return (
    <Space.Compact block>
      {input}
      <Select
        className="cl-unit"
        aria-label={`Unit of ${label.toLowerCase()}`}
        value={unit.name}
        options={UNITS[measure].map(({ name }) => ({ value: name, label: name }))}
        onChange={(name) => {
          const chosen = UNITS[measure].find((one) => one.name === name) ?? unit
          setUnit(chosen)
          change(text, chosen.size)
        }}
      />
    </Space.Compact>
  )
}
