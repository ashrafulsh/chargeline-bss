import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { getListNumbersQueryKey, getListSimsQueryKey, listNumbers, listSims } from '../generated/commerce'
import { digitsOf, LEAST_DIGITS } from '../lines/words'
import { Select } from '../ui'
import { FREE_STOCK } from './words'

export interface Choice {
  value: string
  label: string
}

interface FreeStock {
  label: string
  address: string
  read: (pattern: { pattern?: string }, signal: AbortSignal) => Promise<Choice[]>
}

const SHOWN = 20

export const NUMBERS: FreeStock = {
  label: 'Number',
  address: getListNumbersQueryKey()[0],
  read: async (pattern, signal) =>
    (await listNumbers({ ...pattern, state: 'AVAILABLE', limit: SHOWN }, { signal })).items.map(({ id, number }) => ({ value: id, label: number })),
}

export const SIMS: FreeStock = {
  label: 'SIM card',
  address: getListSimsQueryKey()[0],
  read: async (pattern, signal) =>
    (await listSims({ ...pattern, state: 'AVAILABLE', limit: SHOWN }, { signal })).items.map(({ id, iccid }) => ({ value: id, label: iccid })),
}

export function FreeSelect({ stock, value, onChange }: { stock: FreeStock; value: Choice | undefined; onChange: (chosen: Choice) => void }) {
  const id = useId()
  const [typed, setTyped] = useState('')
  const digits = digitsOf(typed)
  const pattern = digits.length < LEAST_DIGITS ? {} : { pattern: digits }
  const { data, error, isPending } = useQuery({
    queryKey: [stock.address, FREE_STOCK, pattern],
    queryFn: ({ signal }) => stock.read(pattern, signal),
    placeholderData: keepPreviousData,
  })
  return (
    <div className="cl-field">
      <label htmlFor={id}>{stock.label}</label>
      <Select
        id={id}
        labelInValue
        showSearch={{ filterOption: false, onSearch: setTyped }}
        loading={isPending}
        placeholder="Type the last digits or pick one"
        value={value ?? null}
        notFoundContent={isPending ? 'Reading the stock' : 'Nothing free ends like this'}
        options={data ?? []}
        onChange={(chosen: Choice) => {
          onChange({ value: chosen.value, label: chosen.label })
        }}
      />
      {error ? <span className="cl-danger">The stock could not be read. {error.message}</span> : null}
    </div>
  )
}
