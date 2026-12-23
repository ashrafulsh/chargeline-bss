import js from '@eslint/js'
import hooks from 'eslint-plugin-react-hooks'
import tseslint from 'typescript-eslint'

const noComments = {
  create: (context) => ({
    Program() {
      for (const comment of context.sourceCode.getAllComments()) {
        context.report({ loc: comment.loc, message: 'Say it with a name, a type or a test.' })
      }
    },
  }),
}

const behindTheDoor = {
  group: ['antd', 'antd/*', '@ant-design/*', 'echarts', 'echarts/*', '@antv/*', 'ag-grid-*', '@rc-component/*', 'rc-*'],
  message: 'Take the part from src/ui, or add it there.',
}

const loadedBehindTheDoor = 'ImportExpression[source.value=/^(antd|@ant-design|echarts|@antv|ag-grid-|@rc-component|rc-)|\\u002Fui\\u002F/]'

export default tseslint.config(
  { ignores: ['dist', 'dist-gallery', 'coverage', 'src/generated'] },
  js.configs.recommended,
  tseslint.configs.strict,
  hooks.configs.flat.recommended,
  { plugins: { chargeline: { rules: { 'no-comments': noComments } } }, rules: { 'chargeline/no-comments': 'error', 'no-await-in-loop': 'error' } },
  {
    files: ['src/**'],
    ignores: ['src/ui/**'],
    rules: {
      'no-restricted-imports': ['error', { patterns: [behindTheDoor, { group: ['**/ui/*'], message: 'Import from the index of src/ui.' }] }],
      'no-restricted-syntax': ['error', { selector: loadedBehindTheDoor, message: behindTheDoor.message }],
    },
  },
)
