import { useQueryClient } from '@tanstack/react-query'
import { useId, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams, type Location } from 'react-router'
import { ifStill, onlyOnce } from '../api/request'
import {
  createOfferingVersion,
  deleteOfferingVersion,
  getReadOfferingVersionQueryKey,
  publishOfferingVersion,
  retireOfferingVersion,
  saveOfferingVersion,
  useReadOffering,
  useReadOfferingVersion,
  type OfferingHistory,
  type OfferingVersion,
  type VersionSummary,
} from '../generated/commerce'
import { usePerson } from '../session/person'
import { asFailure, Button, Changes, ConfirmAction, LeaveGuard, PageHeader, Select, StateView, StatusTag, useAddress, useFormats, type Failure } from '../ui'
import { differences, fieldOf, KINDS, nameOf, placeOf, SECTIONS, stateOf, STATES, wordsOf } from './offers'
import { Part } from './Part'
import { TermsForm } from './TermsForm'

const CATALOG = '/api/commerce/v1/offering'

function useTakeOver() {
  const client = useQueryClient()
  return async (changed?: OfferingVersion) => {
    const known = changed && getReadOfferingVersionQueryKey(changed.id)[0]
    if (changed) client.setQueryData(getReadOfferingVersionQueryKey(changed.id), changed)
    await client.invalidateQueries({ predicate: ({ queryKey: [address] }) => String(address).startsWith(CATALOG) && address !== known })
  }
}

function linesOn(where: string, lines: number, count: (value: number) => string) {
  if (lines === 0) return `No line is on ${where}.`
  return lines === 1 ? `1 line stays on ${where}.` : `${count(lines)} lines stay on ${where}.`
}

function Versions({ versions, shown }: { versions: VersionSummary[]; shown: string }) {
  const { params, change } = useAddress()
  const { moment } = useFormats()
  const id = useId()
  const others = versions.filter((version) => version.id !== shown)
  return (
    <nav aria-label="Versions" className="cl-versions">
      <ul>
        {versions.map((version) => (
          <li key={version.id}>
            <Link to={{ search: `?version=${version.id}` }} aria-current={version.id === shown ? 'page' : undefined}>
              Version {version.number}
            </Link>
            <StatusTag state={stateOf(version)} states={STATES} />
            {version.sellableFrom ? <span className="cl-muted">from {moment(version.sellableFrom)}</span> : null}
          </li>
        ))}
      </ul>
      {others.length > 0 ? (
        <div className="cl-filter">
          <label htmlFor={id}>Compare with</label>
          <Select
            id={id}
            allowClear
            placeholder="Choose a version"
            value={params.get('with')}
            options={others.map(({ id: other, number }) => ({ value: other, label: `Version ${String(number)}` }))}
            onChange={(chosen: string | undefined) => {
              change({ version: shown, with: chosen })
            }}
          />
        </div>
      ) : null}
    </nav>
  )
}

function Words({ version }: { version: OfferingVersion }) {
  const words = wordsOf(version, useFormats())
  return SECTIONS.map((section) => {
    const own = words.filter((word) => word.section === section)
    return (
      <Part key={section} title={section}>
        {own.length === 0 ? <p className="cl-muted">None.</p> : null}
        <dl className="cl-facts cl-terms">
          {own.map(({ label, text }, place) => (
            <div key={`${label} ${String(place)}`}>
              <dt>{label}</dt>
              <dd>{text}</dd>
            </div>
          ))}
        </dl>
      </Part>
    )
  })
}

function Compared({ one, other }: { one: OfferingVersion; other: string }) {
  const { change } = useAddress()
  const formats = useFormats()
  const { data, error, refetch } = useReadOfferingVersion<OfferingVersion, Error>(other)
  if (!data) {
    return error ? (
      <StateView kind="error" title="The other version could not be loaded" failure={asFailure(error)} onRetry={refetch} />
    ) : (
      <StateView kind="loading" label="Loading the other version" />
    )
  }
  const [before, after] = [one, data].sort((left, right) => left.number - right.number) as [OfferingVersion, OfferingVersion]
  const differing = differences(wordsOf(before, formats), wordsOf(after, formats))
  const same = Object.keys({ ...differing.before, ...differing.after }).length === 0
  return (
    <section aria-label="What differs">
      {same ? <p>Both versions hold the same.</p> : <Changes {...differing} heads={[`Version ${String(before.number)}`, `Version ${String(after.number)}`]} />}
      <Button
        onClick={() => {
          change({ with: undefined })
        }}
      >
        Back to version {one.number}
      </Button>
    </section>
  )
}

function Replaced({ id, start }: { id: string; start: string | undefined }) {
  const { count, moment } = useFormats()
  const { data, error } = useReadOfferingVersion<OfferingVersion, Error>(id)
  if (error) return <p className="cl-danger">The version on sale could not be read. {error.message}</p>
  if (!data) return <StateView kind="loading" label="Reading the version on sale" />
  const gap = data.sellableTo !== undefined && start !== undefined && Date.parse(data.sellableTo) < Date.parse(start)
  return (
    <p>
      Version {data.number} is sold until{' '}
      {gap ? `${moment(data.sellableTo ?? '')}. From then on nobody can order the offer until this version starts.` : 'this one starts.'}{' '}
      {linesOn(`version ${String(data.number)}`, data.subscribers, count)}
    </p>
  )
}

function Publish({
  version,
  replaced,
  changed,
  goTo,
}: {
  version: OfferingVersion
  replaced: string | undefined
  changed: boolean
  goTo: (pointer: string) => void
}) {
  const { moment } = useFormats()
  const takeOver = useTakeOver()
  const wanted = useRef<string>(undefined)
  const { faults, terms } = version

  async function publish() {
    try {
      await takeOver(await publishOfferingVersion(version.id, ifStill(version.version)))
    } catch (refused) {
      void takeOver()
      throw refused
    }
  }

  return (
    <>
      <ConfirmAction
        safe
        action="Publish"
        object={nameOf({ name: terms.name, number: version.number })}
        disabled={changed}
        blocked={faults.length > 0}
        keep="Not yet"
        onConfirm={publish}
        onClosed={() => {
          if (wanted.current) goTo(wanted.current)
          wanted.current = undefined
        }}
        effect={(close) =>
          faults.length > 0 ? (
            <>
              <p>These fields keep it from being published:</p>
              <ul className="cl-faults">
                {faults.map(({ pointer, detail }) => (
                  <li key={`${pointer} ${detail}`}>
                    <Button
                      type="link"
                      onClick={() => {
                        wanted.current = fieldOf(pointer)
                        close()
                      }}
                    >
                      {placeOf(pointer)}: {detail}
                    </Button>
                  </li>
                ))}
              </ul>
            </>
          ) : (
            <>
              <p>
                Every check passed. {terms.sellableFrom ? `It is sold from ${moment(terms.sellableFrom)}.` : 'It is sold from the moment you publish.'} A
                published version never changes.
              </p>
              {replaced ? <Replaced id={replaced} start={terms.sellableFrom} /> : null}
            </>
          )
        }
      />
      {changed ? <span className="cl-muted">Save before you publish.</span> : null}
    </>
  )
}

function Version({ version, versions }: { version: OfferingVersion; versions: VersionSummary[] }) {
  const { permissions, tenant } = usePerson()
  const { params } = useAddress()
  const here = useLocation()
  const navigate = useNavigate()
  const { count, moment } = useFormats()
  const takeOver = useTakeOver()
  const dropped = useRef(false)
  const { refetch } = useReadOfferingVersion<OfferingVersion, Error>(version.id)
  const other = params.get('with')
  const tag = ifStill(version.version)
  const object = nameOf({ name: version.terms.name, number: version.number })

  const staysHere = ({ pathname, search }: Location) =>
    dropped.current || (pathname === here.pathname && (new URLSearchParams(search).get('version') ?? versions[0]?.id) === version.id)

  async function drop() {
    await deleteOfferingVersion(version.id, tag)
    dropped.current = true
    await navigate(versions.length === 1 ? '/console/catalog' : { search: '' }, { replace: true })
    await takeOver()
  }

  const compared = other ? <Compared one={version} other={other} /> : null
  if (version.state === 'DRAFT' && permissions.includes('catalog.write')) {
    return (
      <>
        {compared}
        <div hidden={compared !== null}>
          <TermsForm
            version={version}
            zone={tenant?.zone ?? 'UTC'}
            onSave={async (terms) => takeOver(await saveOfferingVersion(version.id, terms, tag))}
            onLoadNewer={async () => (await refetch({ throwOnError: true })).data ?? version}
            beside={({ changed, goTo }) => (
              <>
                {changed ? <LeaveGuard staysOn={staysHere} /> : null}
                {permissions.includes('catalog.publish') ? (
                  <Publish
                    version={version}
                    replaced={versions.find(({ sale }) => sale === 'ON_SALE' || sale === 'PLANNED')?.id}
                    changed={changed}
                    goTo={goTo}
                  />
                ) : null}
                <ConfirmAction
                  action="Delete draft"
                  object={object}
                  effect="What is written in this draft is gone. Published versions stay."
                  onConfirm={drop}
                />
              </>
            )}
          />
        </div>
      </>
    )
  }
  if (compared) return compared
  const onSale = version.state === 'PUBLISHED' && version.sale !== 'ENDED'
  const planned = version.sale === 'PLANNED' && version.terms.sellableFrom && versions.some(({ sale }) => sale === 'ON_SALE')
  const before = planned
    ? ` The version before it still ends on ${moment(version.terms.sellableFrom ?? '')}. After that nobody can order the offer until you publish another version.`
    : ''
  return (
    <>
      <Words version={version} />
      {onSale && permissions.includes('catalog.publish') ? (
        <section aria-label="Sale">
          <ConfirmAction
            action="Stop selling"
            object={object}
            effect={`Nobody can order this version any more, and it cannot be put back on sale.${before} ${linesOn('it', version.subscribers, count)}`}
            onConfirm={async () => takeOver(await retireOfferingVersion(version.id))}
          />
        </section>
      ) : null}
    </>
  )
}

function ChangeOffer({ id }: { id: string }) {
  const { change } = useAddress()
  const takeOver = useTakeOver()
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<Failure>()

  async function start() {
    setRunning(true)
    setFailure(undefined)
    try {
      await takeOver(await createOfferingVersion(id, onlyOnce()))
      change({ version: undefined, with: undefined })
    } catch (refused) {
      setFailure(asFailure(refused))
      void takeOver()
    } finally {
      setRunning(false)
    }
  }

  return (
    <div>
      <Button type="primary" loading={running} onClick={() => void start()}>
        Change this offer
      </Button>
      {failure ? (
        <p role="alert" className="cl-danger">
          {failure.message}
        </p>
      ) : null}
    </div>
  )
}

function Offer({ offer }: { offer: OfferingHistory }) {
  const { permissions } = usePerson()
  const { params } = useAddress()
  const { versions } = offer
  const shown = versions.find(({ id }) => id === params.get('version')) ?? versions[0]
  const { data, error, refetch } = useReadOfferingVersion<OfferingVersion, Error>(shown?.id ?? '')
  const hasDraft = versions.some(({ state }) => state === 'DRAFT')
  return (
    <>
      <PageHeader title={shown?.name ?? offer.code} action={permissions.includes('catalog.write') && !hasDraft ? <ChangeOffer id={offer.id} /> : null}>
        <p className="cl-muted">
          {offer.code}, {KINDS[offer.kind].label.toLowerCase()}
        </p>
      </PageHeader>
      <div className="cl-offer">
        <Versions versions={versions} shown={shown?.id ?? ''} />
        <div>
          {data ? (
            <Version key={data.id} version={data} versions={versions} />
          ) : error ? (
            <StateView kind="error" title="This version could not be loaded" failure={asFailure(error)} onRetry={refetch} />
          ) : (
            <StateView kind="loading" shape="form" label="Loading the version" />
          )}
        </div>
      </div>
    </>
  )
}

export function OfferPage() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useReadOffering<OfferingHistory, Error>(id)
  if (data) return <Offer key={data.id} offer={data} />
  return error ? (
    <StateView kind="error" title="This offer could not be loaded" failure={asFailure(error)} onRetry={refetch} />
  ) : (
    <StateView kind="loading" shape="form" label="Loading the offer" />
  )
}
