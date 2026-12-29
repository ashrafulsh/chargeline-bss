import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { oncePerContent } from '../api/request'
import { nameOf } from '../catalog/offers'
import { getListReratingJobsQueryKey, planReratingJob, type NewReratingJob } from '../generated/charging'
import { useListOfferings, useReadAccount, useReadOffering, type Account, type OfferingHistory, type OfferingPage } from '../generated/commerce'
import { asFailure, Checkbox, FormField, FormPage, Input, PageHeader, Select, StateView, useAddress, useFormValue } from '../ui'

const MOST_OFFERS = 100
const LONGEST_REASON = 500

interface Fields {
  offer?: string
  version?: string
  newOffer?: string
  newVersion?: string
  from?: string
  to?: string
  reason?: string
  dryRun?: boolean
}

const needed = (fault: string) => (value: unknown) => (typeof value === 'string' && value.trim() !== '' ? undefined : fault)

function OfferSelect({ id, value, onChange }: { id?: string; value?: string; onChange?: (offer: string) => void }) {
  const { data, isFetching, error } = useListOfferings<OfferingPage, Error>({ limit: MOST_OFFERS })
  return (
    <Select
      {...(id ? { id } : {})}
      showSearch={{ optionFilterProp: 'label' }}
      placeholder="Choose an offer"
      loading={isFetching}
      value={value ?? null}
      options={(data?.items ?? []).filter(({ state }) => state !== 'DRAFT').map((offer) => ({ value: offer.id, label: `${offer.code}, ${offer.name}` }))}
      notFoundContent={error ? error.message : 'No offer is called like this.'}
      onChange={(chosen) => {
        if (chosen) onChange?.(chosen)
      }}
    />
  )
}

function VersionSelect({ offer, id, value, onChange }: { offer: string | undefined; id?: string; value?: string; onChange?: (version: string) => void }) {
  const { data, isFetching, error } = useReadOffering<OfferingHistory, Error>(offer ?? '', { query: { enabled: offer !== undefined } })
  const versions = (data?.versions ?? []).filter(({ state }) => state !== 'DRAFT')
  return (
    <Select
      {...(id ? { id } : {})}
      disabled={offer === undefined}
      placeholder={offer === undefined ? 'Choose the offer first' : 'Choose a version'}
      loading={isFetching}
      value={versions.some((version) => version.id === value) ? (value ?? null) : null}
      options={versions.map((version) => ({ value: version.id, label: nameOf(version) }))}
      notFoundContent={error ? error.message : 'It was never published.'}
      onChange={(chosen) => {
        if (chosen) onChange?.(chosen)
      }}
    />
  )
}

function Choices({ hasAccount }: { hasAccount: boolean }) {
  const offer = useFormValue<string>(['offer'])
  const newOffer = useFormValue<string>(['newOffer'])
  return (
    <>
      {hasAccount ? null : (
        <>
          <FormField name="offer" label="Charged by the offer" check={needed('Choose the offer whose usage was charged wrongly.')}>
            <OfferSelect />
          </FormField>
          <FormField name="version" label="Its version" check={needed('Choose the version whose usage was charged wrongly.')}>
            <VersionSelect offer={offer} />
          </FormField>
        </>
      )}
      <FormField name="newOffer" label="Take the price from the offer" check={needed('Choose the offer with the right price.')}>
        <OfferSelect />
      </FormField>
      <FormField name="newVersion" label="Its version" check={needed('Choose the version with the right price.')}>
        <VersionSelect offer={newOffer} />
      </FormField>
      <FormField name="from" label="First day of use" hint="At most 90 days ago." check={needed('Give the first day.')}>
        <Input type="date" />
      </FormField>
      <FormField name="to" label="Last day of use" check={needed('Give the last day.')}>
        <Input type="date" />
      </FormField>
      <FormField name="reason" label="Reason" hint="Kept with every charge that changes. The customer does not see it." check={needed('Give a reason.')}>
        <Input.TextArea rows={2} maxLength={LONGEST_REASON} />
      </FormField>
      <FormField name="dryRun" label="How far" tick>
        <Checkbox>Only compare, never change anything</Checkbox>
      </FormField>
    </>
  )
}

function Plan({ account }: { account: Account | undefined }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [once] = useState(oncePerContent)

  async function plan({ version, newVersion = '', from = '', to = '', reason = '', dryRun = false }: Fields) {
    const wish: NewReratingJob = {
      ...(account ? { accountIds: [account.id] } : version ? { offeringVersionId: version } : {}),
      newOfferingVersionId: newVersion,
      from,
      to,
      reason: reason.trim(),
      dryRun,
    }
    const { id } = await planReratingJob(wish, once(wish))
    void client.invalidateQueries({ queryKey: getListReratingJobsQueryKey() })
    await navigate(`/console/charging/rerating?open=${id}`)
  }

  return (
    <FormPage<Fields> submit="Compare" saved="" failureTitle="The job was not planned" onSave={plan}>
      <Choices hasAccount={account !== undefined} />
    </FormPage>
  )
}

export function NewReratingPage() {
  const wanted = useAddress().params.get('account')
  const { data, error, refetch } = useReadAccount<Account, Error>(wanted ?? '', { query: { enabled: wanted !== null } })
  return (
    <>
      <PageHeader title="Rate usage again">
        <p className="cl-under-title">
          {data ? `All usage of account ${data.number} in the days you choose. ` : ''}
          The job compares first. Nothing changes until a second person approves it.
        </p>
      </PageHeader>
      {wanted === null || data ? (
        <Plan account={data} />
      ) : error ? (
        <StateView kind="error" title="This account could not be loaded" failure={asFailure(error)} onRetry={refetch} />
      ) : (
        <StateView kind="loading" shape="form" label="Loading the account" />
      )}
    </>
  )
}
