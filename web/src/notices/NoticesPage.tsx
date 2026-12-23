import { useQueryClient } from '@tanstack/react-query'
import { Alert, Button, Empty, Flex, Form, Input, Skeleton, Table, Tag, Typography } from 'antd'
import { getListNoticesQueryKey, useListNotices, usePostNotice, type NewNotice, type Notice } from '../generated/commerce'

const MAX_CHARACTERS = 280
const WHILE_PENDING = 1000

function checkBody(body = '') {
  const characters = Array.from(body).length
  if (!body.trim()) return Promise.reject(new Error('Write the notice first.'))
  if (characters > MAX_CHARACTERS) {
    return Promise.reject(new Error(`Use at most ${String(MAX_CHARACTERS)} characters, this has ${String(characters)}.`))
  }
  return Promise.resolve()
}

function NoticeForm() {
  const [form] = Form.useForm<NewNotice>()
  const client = useQueryClient()
  const { mutate, isPending, error } = usePostNotice<Error>({
    mutation: {
      onSuccess: () => {
        form.resetFields()
        return client.invalidateQueries({ queryKey: getListNoticesQueryKey() })
      },
    },
  })
  return (
    <Form
      form={form}
      layout="vertical"
      requiredMark={false}
      onFinish={(data) => {
        mutate({ data })
      }}
    >
      {error ? <Alert type="error" showIcon title="The notice is not confirmed. Check the list before you post it again." description={error.message} /> : null}
      <Form.Item name="body" label="Notice" rules={[{ validator: (_rule, body?: string) => checkBody(body) }]}>
        <Input.TextArea rows={3} count={{ show: true, max: MAX_CHARACTERS, strategy: (text) => Array.from(text).length }} />
      </Form.Item>
      <Button type="primary" htmlType="submit" loading={isPending}>
        Post notice
      </Button>
    </Form>
  )
}

function NoticeList() {
  const { data, error, isPending, refetch } = useListNotices<Notice[], Error>({
    query: {
      refetchInterval: ({ state }) => (state.data?.some((notice) => !notice.delivered) ? WHILE_PENDING : false),
    },
  })
  if (isPending) {
    return (
      <div role="status" aria-label="Loading notices">
        <Skeleton active />
      </div>
    )
  }
  if (error) {
    return (
      <Alert
        type="error"
        showIcon
        title="The notices could not be loaded"
        description={error.message}
        action={<Button onClick={() => void refetch()}>Try again</Button>}
      />
    )
  }
  if (data.length === 0) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="No notices yet" />
  return (
    <Table
      rowKey="id"
      size="small"
      pagination={{ pageSize: 20, hideOnSinglePage: true, showSizeChanger: false }}
      dataSource={data}
      columns={[
        { title: 'Notice', dataIndex: 'body', render: (body: string) => <span style={{ overflowWrap: 'anywhere' }}>{body}</span> },
        { title: 'Posted', dataIndex: 'createdAt', width: 200, render: (at: string) => new Date(at).toLocaleString() },
        {
          title: 'State',
          dataIndex: 'delivered',
          width: 120,
          render: (delivered: boolean) => <Tag>{delivered ? 'delivered' : 'pending'}</Tag>,
        },
      ]}
    />
  )
}

export function NoticesPage() {
  return (
    <Flex vertical gap="large">
      <Typography.Title level={1}>Service notices</Typography.Title>
      <NoticeForm />
      <NoticeList />
    </Flex>
  )
}
