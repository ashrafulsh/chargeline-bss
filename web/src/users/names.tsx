import { FormField, Input } from '../ui'

const LONGEST_NAME = 60

function checkName(which: string) {
  return (value: unknown) => (typeof value === 'string' && value.trim() ? undefined : `Write the ${which} name.`)
}

export function NameFields() {
  return (
    <>
      <FormField name="firstName" label="First name" check={checkName('first')}>
        <Input autoComplete="off" maxLength={LONGEST_NAME} />
      </FormField>
      <FormField name="lastName" label="Last name" check={checkName('last')}>
        <Input autoComplete="off" maxLength={LONGEST_NAME} />
      </FormField>
    </>
  )
}
