import { Checkbox } from 'antd'

interface ChoiceListProps {
  label: string
  choices: { value: string; label: string; text: string }[]
  value?: string[]
  onChange?: (chosen: string[]) => void
}

export function ChoiceList({ label, choices, value = [], onChange }: ChoiceListProps) {
  return (
    <div role="group" aria-label={label}>
      <Checkbox.Group
        className="cl-choices"
        value={value}
        {...(onChange ? { onChange } : {})}
        options={choices.map((choice) => ({
          value: choice.value,
          label: (
            <>
              {choice.label} <span className="cl-choice-text">{choice.text}</span>
            </>
          ),
        }))}
      />
    </div>
  )
}
