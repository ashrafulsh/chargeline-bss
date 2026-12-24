import { Checkbox, Radio } from 'antd'
import type { Ref } from 'react'

interface Choices {
  label: string
  choices: { value: string; label: string; text: string }[]
  ref?: Ref<HTMLDivElement>
}

function explained(choices: Choices['choices']) {
  return choices.map(({ value, label, text }) => ({
    value,
    label: (
      <>
        {label} <span className="cl-choice-text">{text}</span>
      </>
    ),
  }))
}

export function ChoiceList({ label, choices, ref, value = [], onChange }: Choices & { value?: string[]; onChange?: (chosen: string[]) => void }) {
  return (
    <div role="group" aria-label={label} tabIndex={-1} {...(ref ? { ref } : {})}>
      <Checkbox.Group className="cl-choices" value={value} {...(onChange ? { onChange } : {})} options={explained(choices)} />
    </div>
  )
}

export function OneOf({ label, choices, ref, value, onChange }: Choices & { value?: string; onChange?: (chosen: string) => void }) {
  return (
    <div tabIndex={-1} {...(ref ? { ref } : {})}>
      <Radio.Group
        className="cl-choices"
        aria-label={label}
        value={value ?? null}
        options={explained(choices)}
        onChange={(event) => {
          onChange?.(event.target.value as string)
        }}
      />
    </div>
  )
}
