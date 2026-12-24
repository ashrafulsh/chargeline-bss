import { Link } from 'react-router'
import { useAddress } from './address'

export function PageTabs({ label, tabs }: { label: string; tabs: { name: string; label: string }[] }) {
  const { params } = useAddress()
  const shown = tabs.find(({ name }) => name === params.get('tab')) ?? tabs[0]
  return (
    <nav aria-label={label} className="cl-tabs">
      {tabs.map((tab) => (
        <Link key={tab.name} to={{ search: tab === tabs[0] ? '' : `?tab=${tab.name}` }} aria-current={tab === shown ? 'page' : undefined}>
          {tab.label}
        </Link>
      ))}
    </nav>
  )
}
