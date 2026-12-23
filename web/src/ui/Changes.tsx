function spelled(value: unknown): string {
  if (value === undefined || value === null) return '–'
  if (Array.isArray(value)) return value.map(spelled).join(', ') || 'none'
  return typeof value === 'string' ? value : JSON.stringify(value)
}

type Values = Record<string, unknown>

export function Changes({ before, after }: { before: Values; after: Values }) {
  const fields = [...new Set([...Object.keys(before), ...Object.keys(after)])].sort()
  if (fields.length === 0) return <p>This entry holds no values.</p>
  return (
    <table className="cl-values">
      <thead>
        <tr>
          <th scope="col">Field</th>
          <th scope="col">Before</th>
          <th scope="col">After</th>
        </tr>
      </thead>
      <tbody>
        {fields.map((field) => (
          <tr key={field}>
            <th scope="row">{field}</th>
            <td>{spelled(before[field])}</td>
            <td>{spelled(after[field])}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
