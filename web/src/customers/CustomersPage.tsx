import { useQuery } from '@tanstack/react-query'
import { lookUpCustomer, useListCustomers, type CustomerEntry, type CustomerPage } from '../generated/commerce'
import { usePerson } from '../session/person'
import { DataTable, FilterBar, LinkButton, PageHeader, StateView, useAddress, useFormats, type Column, type Filter } from '../ui'
import { isEmail, KINDS, STATES } from './words'

type Entry = Omit<CustomerEntry, 'accounts'> & { accounts?: number }

const FILTERS: Filter[] = [{ type: 'search', name: 'q', label: 'Name, account number or email address', hidden: true }]

function columnsFor(count: (value: number) => string): Column<Entry>[] {
  return [
    { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name, to: ({ id }) => `/console/customers/${id}` },
    { name: 'kind', title: 'Kind', type: 'text', width: 140, value: ({ kind }) => KINDS[kind].label },
    {
      name: 'account',
      title: 'Account',
      type: 'text',
      width: 200,
      value: ({ account, accounts = 0 }) => (accounts > 1 ? `${account ?? ''} and ${count(accounts - 1)} more` : account),
    },
    { name: 'state', title: 'State', type: 'state', width: 130, value: ({ state }) => state, states: STATES },
  ]
}

function useFound(typed: string, after: string | null) {
  const byEmail = typed.includes('@')
  const list = useListCustomers<CustomerPage, Error>({ ...(typed ? { q: typed } : {}), ...(after === null ? {} : { after }) }, { query: { enabled: !byEmail } })
  const { data, ...lookup } = useQuery<{ items: Entry[] }>({
    queryKey: ['customers with the address', typed],
    queryFn: ({ signal }) => lookUpCustomer({ email: typed }, { signal }),
    enabled: byEmail && isEmail(typed),
    staleTime: 0,
    gcTime: 0,
  })
  return byEmail ? { ...lookup, data, byEmail } : { ...list, byEmail }
}

export function CustomersPage() {
  const { params, hidden } = useAddress()
  const { count } = useFormats()
  const mayWrite = usePerson().permissions.includes('customer.write')
  const typed = (hidden.q ?? '').trim()
  const { data, byEmail, ...answer } = useFound(typed, params.get('after'))
  const columns = columnsFor(count).filter(({ name }) => !byEmail || name !== 'account')
  return (
    <>
      <PageHeader
        title="Customers"
        action={
          mayWrite ? (
            <LinkButton primary to="/console/customers/new">
              New customer
            </LinkButton>
          ) : null
        }
      />
      <FilterBar filters={FILTERS} />
      {byEmail && !isEmail(typed) ? (
        <StateView kind="empty" title="Write the whole email address">
          <p>Addresses are stored in a sealed form, so only the complete one finds its customer.</p>
        </StateView>
      ) : (
        <DataTable<Entry>
          name="customers"
          label="Customers"
          answer={{ ...answer, data: data?.items }}
          columns={columns}
          rowId={({ id, account }) => `${id} ${account ?? ''}`}
          next={data && 'next' in data ? data.next : undefined}
          empty={{ title: 'No customer yet', next: mayWrite ? <p>Create the first one with the button above.</p> : null }}
        />
      )}
    </>
  )
}
