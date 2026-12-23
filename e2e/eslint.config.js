import shared from '../web/eslint.config.js'

export default [...shared, { rules: { 'no-await-in-loop': 'off' } }]
