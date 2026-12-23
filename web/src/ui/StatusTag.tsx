import { CheckCircleOutlined, ClockCircleOutlined, CloseCircleOutlined, MinusCircleOutlined, WarningOutlined } from '@ant-design/icons'
import type { ComponentType } from 'react'

export type Tone = 'quiet' | 'waiting' | 'good' | 'warn' | 'danger'

export type StateMap = Record<string, { word: string; tone: Tone; icon?: ComponentType }>

const ICONS: Record<Tone, ComponentType> = {
  quiet: MinusCircleOutlined,
  waiting: ClockCircleOutlined,
  good: CheckCircleOutlined,
  warn: WarningOutlined,
  danger: CloseCircleOutlined,
}

export function StatusTag({ state, states }: { state: string; states: StateMap }) {
  const { word, tone, icon } = states[state] ?? { word: state, tone: 'quiet' as const, icon: undefined }
  const Icon = icon ?? ICONS[tone]
  return (
    <span className={`cl-status cl-${tone}`} title={word}>
      <Icon aria-hidden />
      <span className="cl-one-line">{word}</span>
    </span>
  )
}
