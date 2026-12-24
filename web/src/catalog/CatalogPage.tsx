import { useListOfferings, type ListOfferingsParams, type Offering, type OfferingPage, type VersionState } from '../generated/commerce'
import { usePerson } from '../session/person'
import { DataTable, FilterBar, LinkButton, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { KINDS, stateOf, STATES } from './offers'

const COLUMNS: Column<Offering>[] = [
  { name: 'code', title: 'Code', type: 'text', width: 200, value: ({ code }) => code, to: ({ id }) => `/console/catalog/${id}` },
  { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name },
  { name: 'kind', title: 'Kind', type: 'text', width: 120, value: ({ kind }) => KINDS[kind].label },
  { name: 'monthly', title: 'A month', type: 'amount', value: ({ monthlyPrice, currency }) => (monthlyPrice ? { amount: monthlyPrice, currency } : undefined) },
  { name: 'state', title: 'State', type: 'state', width: 130, value: stateOf, states: STATES },
  { name: 'next', title: 'Next version', type: 'text', width: 140, value: ({ draftWaiting }) => (draftWaiting ? 'Draft waiting' : undefined) },
]

const FILTERS: Filter[] = [
  {
    type: 'choice',
    name: 'state',
    label: 'State',
    options: [
      { value: 'PUBLISHED', label: 'Published' },
      { value: 'DRAFT', label: 'Draft' },
      { value: 'RETIRED', label: 'Retired' },
    ],
  },
]

export function CatalogPage() {
  const { params } = useAddress()
  const mayWrite = usePerson().permissions.includes('catalog.write')
  const [state, after] = [params.get('state'), params.get('after')]
  const wanted: ListOfferingsParams = { ...(state === null ? {} : { state: state as VersionState }), ...(after === null ? {} : { after }) }
  const { data, ...answer } = useListOfferings<OfferingPage, Error>(wanted)
  return (
    <>
      <PageHeader
        title="Catalog"
        action={
          mayWrite ? (
            <LinkButton primary to="/console/catalog/new">
              New offer
            </LinkButton>
          ) : null
        }
      />
      <FilterBar filters={FILTERS} />
      <DataTable
        name="offers"
        label="Offers"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={data?.next}
        empty={{ title: 'No offer yet', next: mayWrite ? <p>Make the first one with the button above.</p> : null }}
      />
    </>
  )
}
