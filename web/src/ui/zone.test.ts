import { expect, test } from 'vitest'
import { instantOf, wallTime } from './zone'

test.each([
  ['2027-02-01T00:00', 'Europe/Berlin', '2027-01-31T23:00:00.000Z'],
  ['2027-07-01T00:00', 'Europe/Berlin', '2027-06-30T22:00:00.000Z'],
  ['2027-03-28T03:00', 'Europe/Berlin', '2027-03-28T01:00:00.000Z'],
  ['2027-03-28T01:59', 'Europe/Berlin', '2027-03-28T00:59:00.000Z'],
  ['2027-03-14T00:00', 'America/New_York', '2027-03-14T05:00:00.000Z'],
  ['2027-11-07T00:00', 'America/New_York', '2027-11-07T04:00:00.000Z'],
  ['2027-11-08T00:00', 'America/New_York', '2027-11-08T05:00:00.000Z'],
])('%s in %s is the moment %s, and back', (wall, zone, moment) => {
  expect(instantOf(wall, zone)).toBe(moment)
  expect(wallTime(moment, zone)).toBe(wall)
})

test('a time that the clock change leaves out is moved behind it', () => {
  expect(instantOf('2027-03-28T02:30', 'Europe/Berlin')).toBe('2027-03-28T01:30:00.000Z')
})
