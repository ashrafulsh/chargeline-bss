import { useReadBalances, type Balances } from '../generated/charging'

const AS_LONG_AS_THE_SERVER = 5_000

export function useBalances(account: string, enabled = true) {
  return useReadBalances<Balances, Error>(account, { query: { enabled, staleTime: AS_LONG_AS_THE_SERVER } })
}
