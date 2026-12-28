import { PageHeader, PageTabs, useAddress } from '../ui'
import { Files, UploadFile } from './Files'
import { Suspense } from './Suspense'

const TABS = [
  { name: 'files', label: 'Files' },
  { name: 'suspense', label: 'Suspense' },
]

export function MediationPage() {
  const isSuspense = useAddress().params.get('tab') === 'suspense'
  return (
    <>
      <PageHeader title="Usage files" action={isSuspense ? null : <UploadFile />} />
      <PageTabs label="Parts of the usage files" tabs={TABS} />
      {isSuspense ? <Suspense /> : <Files />}
    </>
  )
}
