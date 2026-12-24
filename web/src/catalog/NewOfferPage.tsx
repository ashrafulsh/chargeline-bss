import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { oncePerContent } from '../api/request'
import { createOffering, getListOfferingsQueryKey, type NewOffering } from '../generated/commerce'
import { FormField, FormPage, Input, OneOf, PageHeader } from '../ui'
import { KINDS } from './offers'

const CODE = /^(?=.{1,30}$)[A-Z0-9]+(-[A-Z0-9]+)*$/i
const CHOICES = Object.entries(KINDS).map(([value, kind]) => ({ value, ...kind }))

function checkCode(value: unknown) {
  return typeof value === 'string' && CODE.test(value.trim()) ? undefined : 'Use up to 30 letters and digits, with single hyphens between.'
}

function checkName(value: unknown) {
  return typeof value === 'string' && value.trim() ? undefined : 'Give the offer a name.'
}

function checkKind(value: unknown) {
  return value ? undefined : 'Choose one kind.'
}

export function NewOfferPage() {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [once] = useState(oncePerContent)

  async function create({ code, kind, name }: NewOffering) {
    const offer = { code: code.trim().toUpperCase(), kind, name: name.trim() }
    const { offeringId } = await createOffering(offer, once(offer))
    void client.invalidateQueries({ queryKey: getListOfferingsQueryKey() })
    await navigate(`/console/catalog/${offeringId}`)
  }

  return (
    <>
      <PageHeader title="New offer" />
      <FormPage<NewOffering> submit="Create draft" saved="" failureTitle="The offer was not created" onSave={create}>
        <FormField name="code" label="Code" check={checkCode} hint="Orders and bills name the offer by it. It cannot be changed later.">
          <Input autoComplete="off" spellCheck={false} />
        </FormField>
        <FormField name="name" label="Name" check={checkName}>
          <Input autoComplete="off" maxLength={80} />
        </FormField>
        <FormField name="kind" label="Kind" check={checkKind}>
          <OneOf label="Kind" choices={CHOICES} />
        </FormField>
      </FormPage>
    </>
  )
}
