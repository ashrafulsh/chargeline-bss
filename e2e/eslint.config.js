import shared from '../web/eslint.config.js'

export default [{ ignores: ['playwright-report', 'test-results'] }, ...shared, { rules: { 'no-await-in-loop': 'off' } }]
