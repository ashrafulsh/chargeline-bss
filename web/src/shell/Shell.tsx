import { Layout, Menu, Typography } from 'antd'
import { Link, Outlet, useLocation } from 'react-router'

const AREAS = [
  { key: 'console', label: <Link to="/console">Console</Link> },
  { key: 'care', label: <Link to="/care">Self-care</Link> },
]

export function Shell() {
  const area = useLocation().pathname.split('/')[1] ?? ''
  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Layout.Header>
        <nav aria-label="Main">
          <Menu theme="dark" mode="horizontal" disabledOverflow selectedKeys={[area]} items={AREAS} />
        </nav>
      </Layout.Header>
      <Layout.Content style={{ padding: 24 }}>
        <Outlet />
      </Layout.Content>
    </Layout>
  )
}

export function PlainPage({ title, text }: { title: string; text: string }) {
  return (
    <>
      <Typography.Title level={1}>{title}</Typography.Title>
      <Typography.Paragraph>{text}</Typography.Paragraph>
    </>
  )
}
