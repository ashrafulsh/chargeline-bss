import { defineConfig } from 'orval'

export default defineConfig({
  commerce: {
    input: '../contracts/openapi/commerce.yaml',
    output: {
      target: 'src/generated/commerce.ts',
      client: 'react-query',
      httpClient: 'fetch',
      clean: true,
      override: {
        mutator: { path: 'src/api/request.ts', name: 'request' },
        fetch: { includeHttpResponseReturnType: false },
      },
    },
  },
})
