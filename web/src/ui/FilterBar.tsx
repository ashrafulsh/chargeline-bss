import { Button, Input, Select } from 'antd'
import { useEffect, useEffectEvent, useId, useState } from 'react'
import { useAddress } from './address'

const SETTLE_MILLIS = 300

export type Filter =
  | { type: 'search'; name: string; label: string }
  | { type: 'choice'; name: string; label: string; options: { value: string; label: string }[]; initial?: string }

interface FieldProps {
  id: string
  value: string
  onChange: (value: string) => void
}

function SearchField({ id, value, onChange }: FieldProps) {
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
  const settle = useEffectEvent(() => {
    setSent(typed)
    onChange(typed)
  })
  useEffect(() => {
    if (typed === sent) return
    const timer = setTimeout(settle, SETTLE_MILLIS)
    return () => {
      clearTimeout(timer)
    }
  }, [typed, sent])
  return (
    <Input
      id={id}
      type="search"
      value={typed}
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
      {filter.type === 'search' ? (
        <SearchField id={id} value={value} onChange={onChange} />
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
  const { params, change } = useAddress()
  const [cleared, setCleared] = useState(0)
  const clearable = filters.filter((filter) => filter.type === 'search' || filter.initial === undefined)
  const used = clearable.some(({ name }) => params.has(name))
  return (
    <div role="search" className="cl-filters">
      {filters.map((filter) => (
        <FilterField
          key={`${filter.name} ${String(cleared)}`}
          filter={filter}
          value={params.get(filter.name) ?? ''}
          onChange={(value) => {
            change({ [filter.name]: value }, { replace: filter.type === 'search' })
          }}
        />
      ))}
      {used ? (
        <Button
          type="link"
          onClick={() => {
            setCleared(cleared + 1)
            change(Object.fromEntries(clearable.map(({ name }) => [name, undefined])))
          }}
        >
          Clear filters
        </Button>
      ) : null}
    </div>
  )
}
