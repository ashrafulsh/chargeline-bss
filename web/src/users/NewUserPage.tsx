import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { createUser, getListUsersQueryKey, type NewUser } from '../generated/commerce'
import { Button, Flex, FormField, FormPage, IdText, Input, LinkButton, PageHeader } from '../ui'
import { RolesField } from './roles'

const USERNAME = /^(?=.{3,40}$)[a-z0-9]+([.-][a-z0-9]+)*$/
const LONGEST_NAME = 60

interface Created {
  name: string
  username: string
  password: string
}

function checkName(which: string) {
  return (value: unknown) => (typeof value === 'string' && value.trim() ? undefined : `Write the ${which} name.`)
}

function checkUsername(value: unknown) {
  return typeof value === 'string' && USERNAME.test(value) ? undefined : 'Use 3 to 40 small letters and digits, with single dots or hyphens between.'
}

function takeFocus(area: HTMLElement | null) {
  area?.focus()
}

function HandOver({ created: { name, username, password }, onAnother }: { created: Created; onAnother: () => void }) {
  return (
    <section ref={takeFocus} tabIndex={-1} aria-label="Login created" className="cl-hand-over">
      <PageHeader title="Login created" />
      <p>
        Give {name} both values in person or by phone. The password is shown only now and has to be changed at the first sign-in. Roles that approve money or see
        protected data also ask for a one-time code from a phone app.
      </p>
      <dl className="cl-facts">
        <dt>Username</dt>
        <dd>{username}</dd>
        <dt>One-time password</dt>
        <dd>
          <IdText id={password} />
        </dd>
      </dl>
      <Flex wrap gap="small">
        <LinkButton to="/console/users">Back to staff logins</LinkButton>
        <Button onClick={onAnother}>Create another login</Button>
      </Flex>
    </section>
  )
}

export function NewUserPage() {
  const client = useQueryClient()
  const [created, setCreated] = useState<Created>()

  async function create(user: NewUser) {
    const { password } = await createUser(user)
    setCreated({ name: `${user.firstName} ${user.lastName}`, username: user.username, password })
    await client.invalidateQueries({ queryKey: getListUsersQueryKey() })
  }

  if (created) {
    return (
      <HandOver
        created={created}
        onAnother={() => {
          setCreated(undefined)
        }}
      />
    )
  }
  return (
    <>
      <PageHeader title="New staff login" />
      <FormPage<NewUser> submit="Create login" saved="" failureTitle="The login was not created" onSave={create}>
        <FormField name="firstName" label="First name" check={checkName('first')}>
          <Input autoComplete="off" maxLength={LONGEST_NAME} />
        </FormField>
        <FormField name="lastName" label="Last name" check={checkName('last')}>
          <Input autoComplete="off" maxLength={LONGEST_NAME} />
        </FormField>
        <FormField name="username" label="Username" check={checkUsername}>
          <Input autoComplete="off" autoCapitalize="none" spellCheck={false} />
        </FormField>
        <RolesField />
      </FormPage>
    </>
  )
}
