import { TableOutlined } from '@ant-design/icons'
import { Button, Checkbox, Drawer, Popover, Table, type TableColumnType } from 'antd'
import { useState, type ComponentProps, type Key, type KeyboardEvent, type MouseEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { useAddress } from './address'
import { Amount, type Money } from './Amount'
import { useHiddenColumns } from './columnChoice'
import { CountBar, type Part } from './CountBar'
import { asFailure } from './failure'
import { IdText } from './IdText'
import { PartBoundary } from './PartBoundary'
import { StateView } from './StateView'
import { StatusTag, type StateMap } from './StatusTag'
import { When } from './When'

interface ColumnBase {
  name: string
  title: string
  width?: number
  sortable?: boolean
  optional?: boolean
}

export type Column<Row> = ColumnBase &
  (
    | { type: 'text'; value: (row: Row) => string | null | undefined; to?: (row: Row) => string | undefined }
    | { type: 'time' | 'id'; value: (row: Row) => string | null | undefined }
    | { type: 'amount'; value: (row: Row) => Money | null | undefined }
    | { type: 'counts'; value: (row: Row) => Part[] }
    | { type: 'state'; value: (row: Row) => string | null | undefined; states: StateMap; note?: (row: Row) => string | undefined }
  )

export interface ListAnswer<Row> {
  data: readonly Row[] | undefined
  error: Error | null
  isPending: boolean
  dataUpdatedAt: number
  refetch: () => unknown
}

interface RowDetail<Row> {
  title: (row: Row) => string
  body: (row: Row) => ReactNode
}

interface DataTableProps<Row> {
  name: string
  label: string
  answer: ListAnswer<Row>
  columns: Column<Row>[]
  rowId: (row: Row) => string
  next?: string | undefined
  otherLists?: string[]
  empty: { title: string; next?: ReactNode }
  detail?: RowDetail<Row>
  condensed?: boolean
}

const WIDTH: Record<Column<unknown>['type'], number> = { text: 240, amount: 130, counts: 330, time: 230, state: 150, id: 180 }
const CELL_PADDING = 24
const CURRENCY_WIDTH = 40
const DIGIT_WIDTH = 9.5
const VIRTUAL_ABOVE = 200
const VIRTUAL_HEIGHT = 600
const NOTHING = '–'
const OWN_PARAMETERS = ['sort', 'after', 'open']
const QUIET = { spinning: false, 'aria-live': undefined, 'aria-busy': undefined }
const HALVES = { table: Half, header: { table: Half } }

function Half(props: ComponentProps<'table'>) {
  return <table {...props} role="presentation" />
}

function isControl(target: EventTarget) {
  return target instanceof Element && target.closest('button, a, input') !== null
}

function cell<Row>(column: Column<Row>, row: Row): ReactNode {
  if (column.type === 'amount') {
    const money = column.value(row)
    return money ? <Amount {...money} /> : NOTHING
  }
  if (column.type === 'counts') return <CountBar parts={column.value(row)} />
  const value = column.value(row)
  if (value === null || value === undefined || value === '') return NOTHING
  switch (column.type) {
    case 'time':
      return <When at={value} plain />
    case 'id':
      return <IdText id={value} />
    case 'state': {
      const tag = <StatusTag state={value} states={column.states} />
      const note = column.note?.(row)
      return note ? (
        <>
          {tag} <span className="cl-muted">{note}</span>
        </>
      ) : (
        tag
      )
    }
    case 'text': {
      const to = column.to?.(row)
      return (
        <span className="cl-one-line" title={value} dir="auto">
          {to ? <Link to={to}>{value}</Link> : value}
        </span>
      )
    }
  }
}

function widthOf<Row>(column: Column<Row>, rows: readonly Row[]) {
  if (column.width !== undefined) return column.width
  if (column.type !== 'amount') return WIDTH[column.type]
  const longest = rows.reduce((most, row) => Math.max(most, column.value(row)?.amount.length ?? 0), 0)
  return Math.max(WIDTH.amount, Math.ceil(CELL_PADDING + CURRENCY_WIDTH + longest * DIGIT_WIDTH))
}

function ColumnChoice<Row>({ columns, hidden, onChange }: { columns: Column<Row>[]; hidden: string[]; onChange: (hidden: string[]) => void }) {
  const optional = columns.filter((column) => column.optional)
  if (optional.length === 0) return null
  const boxes = (
    <Checkbox.Group
      className="cl-column-choice"
      options={optional.map(({ name, title }) => ({ value: name, label: title }))}
      value={optional.map(({ name }) => name).filter((name) => !hidden.includes(name))}
      onChange={(shown) => {
        onChange(optional.map(({ name }) => name).filter((name) => !shown.includes(name)))
      }}
    />
  )
  return (
    <div className="cl-table-tools">
      <Popover content={boxes} trigger="click" placement="bottomRight">
        <Button type="text" icon={<TableOutlined aria-hidden />}>
          Columns
        </Button>
      </Popover>
    </div>
  )
}

function Pages({ next }: { next: string | undefined }) {
  const { params, change } = useAddress()
  const later = params.has('after')
  if (!later && !next) return null
  return (
    <nav aria-label="Pages" className="cl-pages">
      <Button
        disabled={!later}
        onClick={() => {
          change({})
        }}
      >
        First page
      </Button>
      <Button
        disabled={!next}
        onClick={() => {
          change({ after: next })
        }}
      >
        Next page
      </Button>
    </nav>
  )
}

function Rows<Row extends object>(props: DataTableProps<Row> & { rows: readonly Row[] }) {
  const { name, label, columns, rows, rowId, next, otherLists = [], empty, detail, condensed = false } = props
  const { params, hidden: typed, change } = useAddress()
  const [hidden, setHidden] = useHiddenColumns(name)
  const sort = params.get('sort') ?? ''

  if (rows.length === 0 && (next || params.has('after'))) {
    return (
      <>
        <StateView kind="empty" title="There is nothing on this page any more" />
        <Pages next={next} />
      </>
    )
  }
  const filtered = Object.keys(typed).length > 0 || [...params.keys()].some((name) => ![...OWN_PARAMETERS, ...otherLists].includes(name))
  if (rows.length === 0 && filtered) {
    return (
      <StateView kind="empty" title="Nothing matches these filters">
        <p>Change or clear a filter to see more.</p>
      </StateView>
    )
  }
  if (rows.length === 0) {
    return (
      <StateView kind="empty" title={empty.title}>
        {empty.next}
      </StateView>
    )
  }

  const shown = columns.filter((column) => !(column.optional && hidden.includes(column.name)))
  const flexible = shown.find((column) => column.type === 'text' && column.width === undefined)
  const width = shown.reduce((total, column) => total + widthOf(column, rows), 0)
  const virtual = rows.length > VIRTUAL_ABOVE
  const tableColumns = shown.map((column): TableColumnType<Row> => {
    const direction = sort === column.name ? 'ascend' : sort === `-${column.name}` ? 'descend' : null
    return {
      key: column.name,
      title: column.title,
      onHeaderCell: () => ({ role: 'columnheader' }),
      onCell: () => ({ role: 'cell' }),
      align: column.type === 'amount' ? 'right' : 'left',
      ...(column === flexible && !virtual ? {} : { width: widthOf(column, rows) }),
      ...(column.sortable ? { sorter: true, sortOrder: direction } : {}),
      render: (_value: unknown, row: Row) => cell(column, row),
    }
  })

  const open = (row: Row) => {
    change({ open: rowId(row) }, { keepPlace: true })
  }

  return (
    <>
      <ColumnChoice columns={columns} hidden={hidden} onChange={setHidden} />
      <div role="table" aria-label={label} aria-rowcount={rows.length + 1}>
        <Table<Row>
          components={HALVES}
          loading={QUIET}
          onHeaderRow={() => ({ role: 'row', 'aria-rowindex': 1 })}
          className={condensed ? 'cl-table cl-condensed' : 'cl-table'}
          size="small"
          tableLayout="fixed"
          rowKey={(row): Key => rowId(row)}
          pagination={false}
          showSorterTooltip={false}
          dataSource={rows}
          columns={tableColumns}
          virtual={virtual}
          scroll={virtual ? { x: width, y: VIRTUAL_HEIGHT } : { x: width }}
          {...(virtual ? {} : { sticky: { offsetHeader: 48 } })}
          rowClassName={(row) => (rowId(row) === params.get('open') ? 'ant-table-row-selected' : '')}
          onChange={(_pages, _filters, sorter) => {
            const { columnKey, order } = Array.isArray(sorter) ? { columnKey: undefined, order: undefined } : sorter
            change({ sort: order ? `${order === 'descend' ? '-' : ''}${String(columnKey)}` : undefined })
          }}
          onRow={(row, index = 0) => ({
            role: 'row',
            'aria-rowindex': index + 2,
            ...(detail
              ? {
                  tabIndex: 0,
                  className: 'cl-opens',
                  onClick: (event: MouseEvent) => {
                    if (!isControl(event.target)) open(row)
                  },
                  onKeyDown: (event: KeyboardEvent) => {
                    if (event.key === 'Enter' && !isControl(event.target)) open(row)
                  },
                }
              : {}),
          })}
        />
      </div>
      <Pages next={next} />
    </>
  )
}

function Body<Row>({ detail, row }: { detail: RowDetail<Row>; row: Row }) {
  return detail.body(row)
}

function Detail<Row>({ detail, rows, rowId }: { detail: RowDetail<Row>; rows: readonly Row[]; rowId: (row: Row) => string }) {
  const { params, change } = useAddress()
  const [seen, setSeen] = useState<Row>()
  const wanted = params.get('open')
  const found = rows.find((row) => rowId(row) === wanted)
  if (found && found !== seen) setSeen(found)
  const shown = seen && (wanted === null || rowId(seen) === wanted) ? seen : undefined
  return (
    <Drawer
      title={<span className="cl-long-text">{shown ? detail.title(shown) : ''}</span>}
      size={480}
      destroyOnHidden
      open={wanted !== null}
      onClose={() => {
        change({ open: undefined }, { keepPlace: true, replace: true })
      }}
    >
      {shown ? (
        <PartBoundary about={rowId(shown)}>
          <Body detail={detail} row={shown} />
        </PartBoundary>
      ) : (
        <StateView kind="empty" title="This entry is not on this page">
          <p>Close this and search for it in the list.</p>
        </StateView>
      )}
    </Drawer>
  )
}

export function DataTable<Row extends object>(props: DataTableProps<Row>) {
  const { answer, label } = props
  const { data, error, isPending, dataUpdatedAt, refetch } = answer
  if (isPending) return <StateView kind="loading" shape="rows" label={`Loading ${label.toLowerCase()}`} />
  if (!data) {
    return <StateView kind="error" title={`The ${label.toLowerCase()} could not be loaded`} failure={asFailure(error)} onRetry={refetch} />
  }
  return (
    <PartBoundary>
      {error ? <StateView kind="old" since={new Date(dataUpdatedAt).toISOString()} failure={asFailure(error)} onRetry={refetch} /> : null}
      <Rows {...props} rows={data} />
      {props.detail ? <Detail detail={props.detail} rows={data} rowId={props.rowId} /> : null}
    </PartBoundary>
  )
}
