import { execFileSync } from 'node:child_process'

export function count(database: string, query: string, value: string): number {
  const answer = execFileSync(
    'docker',
    ['exec', '--interactive', 'chargeline-bss-postgres-1', 'psql', '-U', 'postgres', '-d', database, '-At', '-v', `value=${value}`],
    { input: query, encoding: 'utf8' },
  )
  return Number(answer)
}
