import type { ReactNode } from 'react'
import { useParams } from 'react-router'
import {
  Account,
  Amount,
  AppFrame,
  Button,
  Changes,
  Checkbox,
  ChoiceList,
  ConfirmAction,
  DataTable,
  FilterBar,
  Flex,
  FormField,
  FormPage,
  FormRows,
  IdText,
  Input,
  OneOf,
  PageHeader,
  PageTabs,
  PartBoundary,
  QuantityInput,
  StateView,
  StatusTag,
  StepGraph,
  UiProvider,
  useAddress,
  When,
  type ListAnswer,
} from '../ui'
import { BILL_COLUMNS, BILL_STATES, BILLS, MANY_BILLS, SENT_AT, WIDE_COLUMNS, type Bill } from './bills'

const FAILURE = { message: 'The billing service did not answer within 3 seconds.', traceId: '4bf92f3577b34da6a3ce929d0e0e4736' }

class Refused extends Error {
  readonly status: number
  readonly faults: { pointer: string; detail: string }[]

  constructor(status: number, message: string, faults: { pointer: string; detail: string }[] = []) {
    super(message)
    this.status = status
    this.faults = faults
  }
}

function nothing() {
  return undefined
}

function answer(given: Partial<ListAnswer<Bill>>): ListAnswer<Bill> {
  return { data: undefined, error: null, isPending: false, dataUpdatedAt: Date.parse(SENT_AT), refetch: nothing, ...given }
}

function Bills({ name, given, more }: { name: string; given: Partial<ListAnswer<Bill>>; more?: Partial<Parameters<typeof DataTable<Bill>>[0]> }) {
  return (
    <DataTable
      name={name}
      label="Bills"
      answer={answer(given)}
      columns={BILL_COLUMNS}
      rowId={(bill) => bill.id}
      empty={{ title: 'No bills yet', next: <p>Bills appear here after the first bill run.</p> }}
      {...more}
    />
  )
}

function Case({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section aria-label={title}>
      <h2>{title}</h2>
      {children}
    </section>
  )
}

function Worklist() {
  const { params } = useAddress()
  const search = (params.get('q') ?? '').toLowerCase()
  const state = params.get('state')
  const found = BILLS.filter((bill) => bill.customer.toLowerCase().includes(search) && (!state || bill.state === state))
  return (
    <>
      <PageHeader title="Bills" action={<Button type="primary">Start a bill run</Button>}>
        <span>Period 1 to 30 November 2026</span>
      </PageHeader>
      <FilterBar
        filters={[
          { type: 'search', name: 'q', label: 'Customer' },
          { type: 'choice', name: 'state', label: 'State', options: Object.entries(BILL_STATES).map(([value, { word }]) => ({ value, label: word })) },
        ]}
      />
      <Bills
        name="worklist"
        given={{ data: found }}
        more={{
          next: 'INV-2026-000112',
          detail: {
            title: (bill) => `Bill ${bill.number}`,
            body: (bill) => (
              <Flex vertical align="start" gap="middle">
                <span className="cl-long-text">{bill.customer}</span>
                <StatusTag state={bill.state} states={BILL_STATES} />
                <span>
                  To pay <Amount amount={bill.total} currency={bill.currency} />
                </span>
                <span>
                  Sent <When at={bill.sent} />
                </span>
                <ConfirmAction
                  action="Void bill"
                  object={bill.number}
                  effect="The customer gets a credit note. This cannot be undone."
                  askReason
                  onConfirm={() => Promise.resolve()}
                />
              </Flex>
            ),
          },
        }}
      />
    </>
  )
}

function TableStates() {
  return (
    <>
      <PageHeader title="States of a table" />
      <Case title="Loading">
        <Bills name="loading" given={{ isPending: true }} />
      </Case>
      <Case title="Empty">
        <Bills name="empty" given={{ data: [] }} />
      </Case>
      <Case title="Failed">
        <Bills name="failed" given={{ error: new Error(FAILURE.message) }} />
      </Case>
      <Case title="Old rows after a failure">
        <Bills name="old" given={{ data: BILLS.slice(0, 2), error: new Error(FAILURE.message) }} />
      </Case>
    </>
  )
}

function WideTable() {
  return (
    <>
      <PageHeader title="Long and wide table" />
      <Bills name="wide" given={{ data: MANY_BILLS }} more={{ columns: WIDE_COLUMNS, condensed: true }} />
    </>
  )
}

function States() {
  return (
    <>
      <PageHeader title="States of a page" />
      <Case title="Loading">
        <StateView kind="loading" label="Loading the customer" />
      </Case>
      <Case title="Loading a form">
        <StateView kind="loading" shape="form" label="Loading the address" />
      </Case>
      <Case title="Empty">
        <StateView kind="empty" title="No customer has this number">
          <p>Check the number, or search by name.</p>
        </StateView>
      </Case>
      <Case title="Failed">
        <StateView kind="error" title="The customer could not be loaded" failure={FAILURE} onRetry={nothing} />
      </Case>
      <Case title="Not allowed">
        <StateView kind="forbidden" permission="invoice.read" />
      </Case>
      <Case title="Old data">
        <StateView kind="old" since={SENT_AT} failure={FAILURE} onRetry={nothing} />
      </Case>
      <Case title="A part that stopped">
        <PartBoundary>
          <Broken />
        </PartBoundary>
      </Case>
    </>
  )
}

function Broken(): ReactNode {
  throw new Error('This part stops on purpose.')
}

interface Address {
  street: string
  city: string
}

function AddressForm({ onSave }: { onSave: () => Promise<unknown> }) {
  return (
    <FormPage<Address>
      submit="Save address"
      saved="Address saved."
      initial={{ street: 'Lange Strasse 5', city: 'Bergen' }}
      onSave={onSave}
      onLoadNewer={() => Promise.resolve({ street: 'Neue Strasse 6', city: 'Oslo' })}
    >
      <FormField name="street" label="Street and number">
        <Input />
      </FormField>
      <FormField name="city" label="City">
        <Input />
      </FormField>
    </FormPage>
  )
}

function RowsForm() {
  return (
    <FormPage
      wide
      submit="Save parcels"
      saved="Parcels saved."
      initial={{
        parcels: [
          { price: '0.045', data: 5 * 1024 ** 3, time: 90, texts: 1, fragile: true },
          { price: '999999999.999999', data: 1_000_000_000_000_001, time: 3600, texts: 100_000 },
        ],
      }}
      onSave={() => Promise.resolve()}
      beside={({ changed }) => (
        <ConfirmAction
          safe
          action="Send parcels"
          object="2 parcels"
          disabled={changed}
          blocked
          keep="Not yet"
          effect={() => <p>Parcel 2 has no address.</p>}
          onConfirm={() => Promise.resolve()}
        />
      )}
    >
      <FormRows name="parcels" label="Parcel" add="Add a parcel" blank={{}}>
        {(row) => (
          <>
            <FormField name={[row, 'price']} label="Price" hint="EUR 0.054 with tax">
              <Input suffix="EUR" />
            </FormField>
            <FormField name={[row, 'data']} label="Data">
              <QuantityInput label="Data" measure="BYTE" />
            </FormField>
            <FormField name={[row, 'time']} label="Time">
              <QuantityInput label="Time" measure="SECOND" />
            </FormField>
            <FormField name={[row, 'texts']} label="Texts">
              <QuantityInput label="Texts" measure="MESSAGE" />
            </FormField>
            <FormField name={[row, 'fragile']} label="Handling" tick>
              <Checkbox>Fragile</Checkbox>
            </FormField>
          </>
        )}
      </FormRows>
    </FormPage>
  )
}

const STREET = (
  <FormField name="street" label="Street and number">
    <Input />
  </FormField>
)
const CITY = (
  <FormField name="city" label="City" check={(city) => (city ? undefined : 'Write the city.')}>
    <Input />
  </FormField>
)

function StepsForm() {
  return (
    <FormPage<Address>
      submit="Save address"
      saved="Address saved."
      initial={{ street: 'Lange Strasse 5' }}
      onSave={() => Promise.resolve()}
      steps={[
        { title: 'Street', names: ['street'], fields: STREET },
        { title: 'City', names: ['city'], fields: CITY },
      ]}
    />
  )
}

function Forms() {
  return (
    <>
      <PageHeader title="Form" />
      <Case title="Refused fields">
        <AddressForm
          onSave={() =>
            Promise.reject(
              new Refused(422, 'Two fields need a change.', [
                { pointer: '#/street', detail: 'This street does not exist in Bergen.' },
                { pointer: '#/city', detail: 'Write the city as on the identity card.' },
              ]),
            )
          }
        />
      </Case>
      <Case title="Changed by somebody else">
        <AddressForm onSave={() => Promise.reject(new Refused(412, 'The address was saved at 09:14 by another agent. Your text is still here.'))} />
      </Case>
      <Case title="Saved">
        <AddressForm onSave={() => Promise.resolve()} />
      </Case>
      <Case title="Choices with an explanation">
        <ChoiceList
          label="Roles"
          value={['agent']}
          choices={[
            { value: 'agent', label: 'Agent', text: 'Serves customers.' },
            {
              value: 'supervisor',
              label: 'Supervisor of the evening shift for business customers',
              text: 'Approves balance changes up to EUR 99,999.99 and sees protected customer data of every branch.',
            },
          ]}
        />
      </Case>
      <Case title="One of several">
        <OneOf
          label="Delivery"
          value="post"
          choices={[
            { value: 'post', label: 'By post', text: 'Arrives after two or three days.' },
            { value: 'shop', label: 'In a shop', text: 'The customer brings an identity card.' },
          ]}
        />
      </Case>
      <Case title="Rows and quantities">
        <RowsForm />
      </Case>
      <Case title="In steps">
        <StepsForm />
      </Case>
    </>
  )
}

function Values() {
  return (
    <>
      <PageHeader title="Values" />
      <PageTabs
        label="About the values"
        tabs={[
          { name: 'overview', label: 'Overview' },
          { name: 'accounts', label: 'Accounts' },
          { name: 'history', label: 'History of all changes' },
        ]}
      />
      <Case title="Amounts">
        <Flex vertical align="end" style={{ width: 200 }}>
          {['1111.11', '8888.88', '-52.58', '-0.00', '99999999999999.99'].map((amount) => (
            <Amount key={amount} amount={amount} currency="EUR" />
          ))}
          <Amount amount="1500" currency="JPY" />
        </Flex>
      </Case>
      <Case title="Times">
        <Flex vertical align="start" gap="small">
          <When at="2026-11-30T23:00:00Z" />
          <When at="2027-07-01T09:30:00Z" />
          <When at="next Tuesday" />
        </Flex>
      </Case>
      <Case title="Numbers of things">
        <Flex vertical gap="small">
          <IdText id="INV-2026-000112" />
          <IdText id="019430c2-7a00-7000-8000-00000000beef" />
        </Flex>
      </Case>
      <Case title="States of a bill">
        <Flex vertical gap="small">
          {[...Object.keys(BILL_STATES), 'SOMETHING_NEW'].map((state) => (
            <StatusTag key={state} state={state} states={BILL_STATES} />
          ))}
        </Flex>
      </Case>
      <Case title="Before and after">
        <Changes
          before={{ lastName: 'Lindqvist', roles: ['agent'], reason: undefined }}
          after={{
            lastName: 'Lindqvist-Oyelaran of Hohenzollernbruecke',
            roles: ['agent', 'billing-manager'],
            reason: 'Married',
            phone: '*** 1f0c5b7a9e21d4c3',
          }}
        />
      </Case>
      <Case title="Find by whole names and days">
        <FilterBar
          filters={[
            { type: 'search', name: 'person', label: 'Person', whole: 'Full username' },
            { type: 'date', name: 'from', label: 'From' },
            { type: 'date', name: 'to', label: 'To' },
          ]}
        />
      </Case>
    </>
  )
}

function Actions() {
  return (
    <>
      <PageHeader title="Actions" action={<Button type="primary">Main action</Button>}>
        <span>A page has one main action</span>
      </PageHeader>
      <Case title="Buttons">
        <Flex wrap gap="small">
          <Button type="primary">Post payment</Button>
          <Button>Try again</Button>
          <Button type="link">Clear filters</Button>
          <Button disabled>Not possible now</Button>
        </Flex>
      </Case>
      <Case title="Cannot be undone">
        <ConfirmAction
          action="Void bill"
          object="INV-2026-000112"
          effect="The customer gets a credit note of EUR 52.58. This cannot be undone."
          askReason
          onConfirm={() => Promise.reject(new Error('The bill was paid a moment ago and can no longer be voided.'))}
        />
      </Case>
    </>
  )
}

const STEP_STATES = {
  DONE: { word: 'Done', tone: 'good' },
  FAILED: { word: 'Failed', tone: 'danger' },
  WAITS: { word: 'Waits', tone: 'quiet' },
  RUNNING: { word: 'Running', tone: 'waiting' },
} as const

function Steps() {
  return (
    <>
      <PageHeader title="Steps" />
      <StepGraph
        title="Steps of a delivery"
        rowTitle="Parcel"
        rows={[
          { id: 'one', name: 'parcel 1', title: '1. Phone with charger' },
          { id: 'two', name: 'parcel 2', title: '2. Case that fits the phone of parcel 1 and nothing else' },
        ]}
        states={STEP_STATES}
        steps={[
          { id: '1a', row: 'one', title: 'Pack', state: 'DONE', after: [] },
          { id: '1b', row: 'one', title: 'Send', state: 'FAILED', after: ['1a'], note: 'Sent 6 times', stuck: true },
          { id: '2a', row: 'two', title: 'Pack', state: 'RUNNING', after: [] },
          { id: '2b', row: 'two', title: 'Send', state: 'WAITS', after: ['2a', '1b'] },
        ]}
      />
    </>
  )
}

const PAGES: Record<string, { label: string; Page: () => ReactNode }> = {
  worklist: { label: 'Worklist', Page: Worklist },
  'table-states': { label: 'States of a table', Page: TableStates },
  'wide-table': { label: 'Long and wide table', Page: WideTable },
  states: { label: 'States of a page', Page: States },
  form: { label: 'Form', Page: Forms },
  values: { label: 'Values', Page: Values },
  actions: { label: 'Actions', Page: Actions },
  steps: { label: 'Steps', Page: Steps },
}

export function Gallery() {
  const { part = 'worklist' } = useParams()
  const Page = PAGES[part]?.Page ?? Worklist
  return (
    <UiProvider locale="en-GB" zone="Europe/Berlin" user="gallery">
      <AppFrame
        tasks={Object.entries(PAGES).map(([name, { label }]) => ({ to: `/dev/ui/${name}`, label }))}
        operator="Nordwind Mobile Networks"
        search={<Input type="search" aria-label="Find a customer" placeholder="Name, phone number or bill number" />}
        account={<Account name="Maria Lindqvist" onSignOut={() => Promise.resolve()} />}
      >
        <Page key={part} />
      </AppFrame>
    </UiProvider>
  )
}
