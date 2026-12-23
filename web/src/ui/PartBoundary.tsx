import { Component, type ReactNode } from 'react'
import { asFailure, type Failure } from './failure'
import { StateView } from './StateView'

export class PartBoundary extends Component<{ children: ReactNode; about?: string | undefined }, { failure?: Failure | undefined }> {
  override state: { failure?: Failure | undefined } = {}

  static getDerivedStateFromError(thrown: unknown) {
    return { failure: asFailure(thrown) }
  }

  override componentDidUpdate(before: { about?: string | undefined }) {
    if (this.state.failure && before.about !== this.props.about) this.setState({ failure: undefined })
  }

  override render() {
    const { failure } = this.state
    if (!failure) return this.props.children
    return (
      <StateView
        kind="error"
        title="This part of the page stopped working"
        failure={{ message: 'The rest of the page still works. Your data is not changed.' }}
        onRetry={() => {
          this.setState({ failure: undefined })
        }}
      />
    )
  }
}
