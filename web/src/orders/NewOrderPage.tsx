import { Link } from 'react-router'
import { useReadAccount, type Account } from '../generated/commerce'
import { asFailure, PageHeader, StateView, useAddress } from '../ui'
import { Cart } from './Cart'

export function NewOrderPage() {
  const id = useAddress().params.get('accountId') ?? ''
  const { data, error, refetch } = useReadAccount<Account, Error>(id, { query: { enabled: id !== '' } })
  if (id === '') {
    return (
      <>
        <PageHeader title="New order" />
        <StateView kind="empty" title="An order belongs to an account">
          <p>
            Open one in <Link to="/console/customers">Customers</Link> and begin the order there.
          </p>
        </StateView>
      </>
    )
  }
  if (data) {
    return (
      <>
        <PageHeader title="New order">
          <p className="cl-under-title">
            <Link to={`/console/customers/${data.customerId}?tab=accounts&account=${data.id}`}>{data.number}</Link>
          </p>
        </PageHeader>
        <Cart account={data} />
      </>
    )
  }
  return error ? (
    <StateView kind="error" title="This account could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the account" />
  )
}
