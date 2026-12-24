import { Button, Input, Select } from 'antd'
import { useEffect, useEffectEvent, useId, useState } from 'react'
import { useNavigation } from 'react-router'
import { useAddress } from './address'

const SETTLE_MILLIS = 300

export type Filter =
  | { type: 'search'; name: string; label: string; whole?: string; hidden?: boolean }
  | { type: 'date'; name: string; label: string }
  | { type: 'choice'; name: string; label: string; options: { value: string; label: string }[]; initial?: string }

interface FieldProps {
  id: string
  value: string
  onChange: (value: string) => void
}

function TypedField({ id, value, onChange, type, whole }: FieldProps & { type: 'search' | 'date'; whole?: string | undefined }) {
  const [typed, setTyped] = useState(value)
  const [sent, setSent] = useState(value)
  const [seen, setSeen] = useState(value)
  if (value !== seen) {
    setSeen(value)
    if (value !== sent) {
      setSent(value)
      setTyped(value)
    }
  }
  const leaving = useNavigation().state !== 'idle'
  const send = () => {
    if (typed === sent || leaving) return
    setSent(typed)
    onChange(typed)
  }
  const settle = useEffectEvent(send)
  useEffect(() => {
    if (whole || typed === sent) return
    const timer = setTimeout(settle, SETTLE_MILLIS)
    return () => {
      clearTimeout(timer)
    }
  }, [typed, sent, whole])
  return (
    <Input
      id={id}
      type={type}
      value={typed}
      placeholder={whole}
      {...(whole ? { onBlur: send, onPressEnter: send } : {})}
      onChange={(event) => {
        setTyped(event.target.value)
      }}
    />
  )
}

function FilterField({ filter, value, onChange }: { filter: Filter; value: string; onChange: (value: string) => void }) {
  const id = useId()
  return (
    <div className={`cl-filter cl-filter-${filter.type}`}>
      <label htmlFor={id}>{filter.label}</label>
      {filter.type !== 'choice' ? (
        <TypedField id={id} value={value} onChange={onChange} type={filter.type} whole={filter.type === 'search' ? filter.whole : undefined} />
      ) : (
        <Select
          id={id}
          allowClear={filter.initial === undefined}
          placeholder="All"
          value={value || (filter.initial ?? null)}
          options={filter.options}
          onChange={(chosen) => {
            onChange(chosen ?? '')
          }}
        />
      )}
    </div>
  )
}

export function FilterBar({ filters }: { filters: Filter[] }) {
  const { params, hidden, change } = useAddress()
  const [cleared, setCleared] = useState(0)
  const clearable = filters.filter((filter) => filter.type !== 'choice' || filter.initial === undefined)
  const used = clearable.some(({ name }) => params.has(name) || name in hidden)
  const keepsHidden = (filter: Filter) => filter.type === 'search' && filter.hidden === true
  return (
    <div role="search" className="cl-filters">
      {filters.map((filter) => (
        <FilterField
          key={`${filter.name} ${String(cleared)}`}
          filter={filter}
          value={(keepsHidden(filter) ? hidden[filter.name] : params.get(filter.name)) ?? ''}
          onChange={(value) => {
            const others = Object.fromEntries(Object.entries(hidden).filter(([name]) => name !== filter.name))
            if (keepsHidden(filter)) change({}, { replace: true, hidden: value ? { ...others, [filter.name]: value } : others })
            else change({ [filter.name]: value }, { replace: filter.type !== 'choice' })
          }}
        />
      ))}
      {used ? (
        <Button
          type="link"
          onClick={() => {
            setCleared(cleared + 1)
            change(Object.fromEntries(clearable.map(({ name }) => [name, undefined])), { hidden: {} })
          }}
        >
          Clear filters
        </Button>
      ) : null}
    </div>
  )
}
