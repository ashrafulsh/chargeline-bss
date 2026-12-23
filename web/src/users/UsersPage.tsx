import { useQueryClient } from '@tanstack/react-query'
import { ifStill } from '../api/request'
import {
  changeUser,
  getListUsersQueryKey,
  getReadUserQueryKey,
  useChangeUser,
  useListUsers,
  useReadUser,
  type User,
  type UserChange,
  type UserPage,
  type UserWithRoles,
} from '../generated/commerce'
import { asFailure, Button, ConfirmAction, DataTable, Flex, FormPage, LinkButton, PageHeader, StateView, StatusTag, useAddress, type Column, type StateMap } from '../ui'
import { NameFields } from './names'
import { RolesField } from './roles'

type Name = Pick<User, 'firstName' | 'lastName'>

const STATES: StateMap = {
  open: { word: 'can sign in', tone: 'good' },
  locked: { word: 'locked', tone: 'quiet' },
}

const COLUMNS: Column<User>[] = [
  { name: 'name', title: 'Name', type: 'text', value: nameOf },
  { name: 'username', title: 'Username', type: 'text', width: 320, value: (user) => user.username },
  { name: 'state', title: 'State', type: 'state', value: stateOf, states: STATES },
]

function nameOf({ firstName, lastName }: User) {
  return `${firstName} ${lastName}`
}

function nameFields({ firstName, lastName }: User): Name {
  return { firstName, lastName }
}

function stateOf({ enabled }: User) {
  return enabled ? 'open' : 'locked'
}

function useTakeOver() {
  const client = useQueryClient()
  return (changed: UserWithRoles) => {
    client.setQueryData(getReadUserQueryKey(changed.user.id), changed)
    return client.invalidateQueries({ queryKey: getListUsersQueryKey() })
  }
}

function Unlock({ id, version }: { id: string; version: string }) {
  const client = useQueryClient()
  const { mutate, isPending, error } = useChangeUser<Error>({
    mutation: { onSuccess: useTakeOver(), onError: () => client.invalidateQueries({ queryKey: getReadUserQueryKey(id) }) },
    request: ifStill(version),
  })
  return (
    <>
      {error ? (
        <p role="alert" className="cl-danger">
          Still locked. {asFailure(error).message}
        </p>
      ) : null}
      <Button
        loading={isPending}
        onClick={() => {
          mutate({ id, data: { enabled: true } })
        }}
      >
        Unlock login
      </Button>
    </>
  )
}

function Login({ id }: { id: string }) {
  const { data, error, refetch } = useReadUser<UserWithRoles, Error>(id, { query: { gcTime: 0 } })
  const takeOver = useTakeOver()
  if (!data) {
    return error ? (
      <StateView kind="error" title="This login could not be loaded" failure={asFailure(error)} onRetry={refetch} />
    ) : (
      <StateView kind="loading" shape="form" label="Loading the login" />
    )
  }
  const { user, roles, version } = data
  const change = async (wanted: UserChange) => takeOver(await changeUser(id, wanted, ifStill(version)))
  const readAgain = async () => (await refetch({ throwOnError: true })).data ?? data
  const lock = async () => {
    try {
      await change({ enabled: false })
    } catch (refused) {
      void refetch()
      throw refused
    }
  }
  return (
    <>
      <Flex wrap gap="middle" component="section" aria-label="Login">
        <span className="cl-long-text">{user.username}</span>
        <StatusTag state={stateOf(user)} states={STATES} />
      </Flex>
      <section aria-label="Name">
        <FormPage<Name>
          submit="Save name"
          saved="Name saved."
          initial={nameFields(user)}
          onSave={change}
          onLoadNewer={async () => nameFields((await readAgain()).user)}
        >
          <NameFields />
        </FormPage>
      </section>
      <section aria-label="Roles">
        <FormPage<Pick<UserWithRoles, 'roles'>>
          submit="Save roles"
          saved="Roles saved."
          initial={{ roles }}
          onSave={change}
          onLoadNewer={async () => ({ roles: (await readAgain()).roles })}
        >
          <RolesField />
          <p className="cl-muted">Saving signs the person out everywhere. The new roles count from the next sign-in.</p>
        </FormPage>
      </section>
      <section aria-label="Sign-in">
        {user.enabled ? (
          <ConfirmAction
            action="Lock login"
            object={user.username}
            effect={`${nameOf(user)} is signed out everywhere at once and cannot sign in again until the login is unlocked.`}
            onConfirm={lock}
          />
        ) : (
          <Unlock id={id} version={version} />
        )}
      </section>
    </>
  )
}

export function UsersPage() {
  const after = useAddress().params.get('after')
  const { data, ...answer } = useListUsers<UserPage, Error>(after === null ? undefined : { after })
  return (
    <>
      <PageHeader
        title="Staff logins"
        action={
          <LinkButton primary to="/console/users/new">
            Add a login
          </LinkButton>
        }
      />
      <DataTable
        name="users"
        label="Staff logins"
        answer={{ ...answer, data: data?.items }}
        columns={COLUMNS}
        rowId={(user) => user.id}
        next={data?.next}
        empty={{ title: 'No staff logins yet', next: <p>Add the first one with the button above.</p> }}
        detail={{ title: nameOf, body: ({ id }) => <Login key={id} id={id} /> }}
      />
    </>
  )
}
