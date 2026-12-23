import { Tooltip } from 'antd'
import { useSettings } from './settings'

const SHORT: Intl.DateTimeFormatOptions = {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  timeZoneName: 'short',
}
const EXACT: Intl.DateTimeFormatOptions = { ...SHORT, weekday: 'long', month: 'long', second: '2-digit', fractionalSecondDigits: 3, timeZoneName: 'longOffset' }

export function When({ at, plain = false }: { at: string; plain?: boolean }) {
  const { locale, zone } = useSettings()
  const time = new Date(at)
  if (Number.isNaN(time.getTime())) return <span>{at}</span>
  const show = (options: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat(locale, { ...options, timeZone: zone }).format(time)
  if (plain) {
    return (
      <time className="cl-figures" dateTime={at}>
        {show(SHORT)}
      </time>
    )
  }
  return (
    <Tooltip title={`${show(EXACT)}, ${zone}`} trigger={['hover', 'focus']}>
      <time className="cl-figures cl-when" dateTime={at} tabIndex={0}>
        {show(SHORT)}
      </time>
    </Tooltip>
  )
}
