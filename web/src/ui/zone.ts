function asUtc(wall: string) {
  return Date.parse(`${wall}:00Z`)
}

export function wallTime(moment: string, zone: string) {
  const text = new Intl.DateTimeFormat('sv-SE', { dateStyle: 'short', timeStyle: 'short', timeZone: zone }).format(new Date(moment))
  return text.replace(' ', 'T')
}

export function instantOf(wall: string, zone: string) {
  const wanted = asUtc(wall)
  const aheadAt = (time: number) => asUtc(wallTime(new Date(time).toISOString(), zone)) - time
  const near = wanted - aheadAt(wanted)
  const found = wanted - aheadAt(near)
  return new Date(wallTime(new Date(found).toISOString(), zone) === wall ? found : Math.max(found, near)).toISOString()
}
