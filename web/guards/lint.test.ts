import { ESLint } from 'eslint'
import { expect, test } from 'vitest'

const eslint = new ESLint()

async function findings(filePath: string, code: string) {
  const [result] = await eslint.lintText(code, { filePath })
  return result?.messages.map(({ ruleId }) => ruleId)
}

test.each([
  "import { Table } from 'antd'\nexport const T = Table\n",
  "import Table from 'antd/es/table'\nexport const T = Table\n",
  "import { MenuOutlined } from '@ant-design/icons'\nexport const T = MenuOutlined\n",
  "import Table from '@rc-component/table'\nexport const T = Table\n",
  "import { DataTable } from '../ui/DataTable'\nexport const T = DataTable\n",
])('a feature cannot go around the shared parts: %s', async (code) => {
  expect(await findings('src/notices/Fake.tsx', code)).toEqual(['no-restricted-imports'])
})

test.each([
  "export const T = () => import('antd')\n",
  "export const T = () => import('../ui/DataTable')\n",
  "export const T = () => import('echarts/core')\n",
])('a feature cannot load around the shared parts later: %s', async (code) => {
  expect(await findings('src/notices/Fake.tsx', code)).toEqual(['no-restricted-syntax'])
})

test('the shared parts may use Ant Design, and a feature may use the shared parts', async () => {
  expect(await findings('src/ui/Fake.tsx', "import { Table } from 'antd'\nexport const T = Table\n")).toEqual([])
  expect(await findings('src/notices/Fake.tsx', "import { DataTable } from '../ui'\nexport const T = DataTable\n")).toEqual([])
})

test('an await in a loop is refused', async () => {
  const code = 'export async function all(urls: string[]) {\n  for (const url of urls) await fetch(url)\n}\n'
  expect(await findings('src/notices/Fake.ts', code)).toEqual(['no-await-in-loop'])
})
