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

export default tseslint.config(
  { ignores: ['dist', 'coverage', 'src/generated'] },
  js.configs.recommended,
  tseslint.configs.strict,
  hooks.configs.flat.recommended,
  { plugins: { chargeline: { rules: { 'no-comments': noComments } } }, rules: { 'chargeline/no-comments': 'error' } },
)
