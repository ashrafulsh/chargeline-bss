import { defineConfig } from 'orval'

const client = (contract: string) =>
  ({
    input: `../contracts/openapi/${contract}.yaml`,
    output: {
      target: `src/generated/${contract}.ts`,
      client: 'react-query',
      httpClient: 'fetch',
      urlEncodeParameters: true,
      override: {
        mutator: { path: 'src/api/request.ts', name: 'request' },
        fetch: { includeHttpResponseReturnType: false },
      },
    },
  }) as const

export default defineConfig({ commerce: client('commerce'), charging: client('charging'), insight: client('insight'), mediation: client('mediation'), ops: client('ops') })
