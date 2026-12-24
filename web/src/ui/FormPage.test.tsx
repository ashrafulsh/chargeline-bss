import { act, cleanup, fireEvent, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import type { Failure } from './failure'
import { FormField, FormPage, Input } from './index'
import { show } from './testing'

interface Address {
  street: string
  city: string
}

class Refused extends Error implements Failure {
  readonly status: number
  readonly faults: Failure['faults']

  constructor(status: number, faults?: Failure['faults']) {
    super('The address was refused.')
    this.status = status
    this.faults = faults
  }
}

const save = vi.fn<(values: Address) => Promise<unknown>>()
const loadNewer = vi.fn<() => Promise<Partial<Address>>>()

function form(clearAfterSave = false) {
  return (
    <FormPage<Address> submit="Save address" saved="Address saved." clearAfterSave={clearAfterSave} onSave={save} onLoadNewer={loadNewer}>
      <FormField name="street" label="Street">
        <Input />
      </FormField>
      <FormField name="city" label="City" check={(city) => (city ? undefined : 'Write the city.')}>
        <Input />
      </FormField>
    </FormPage>
  )
}

function field(label: string) {
  return screen.getByLabelText<HTMLInputElement>(label)
}

async function fillAndSave() {
  await userEvent.type(field('Street'), 'Long Lane 5')
  await userEvent.type(field('City'), 'Bergen')
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
}

afterEach(() => {
  cleanup()
  save.mockReset()
  loadNewer.mockReset()
})

test('two refused fields show their reason, the first has the focus and the text is still there', async () => {
  save.mockRejectedValue(
    new Refused(422, [
      { pointer: '#/street', detail: 'No such street.' },
      { pointer: '#/city', detail: 'No such city.' },
    ]),
  )
  show(form())
  await fillAndSave()
  expect(await screen.findByText('No such street.')).toBeTruthy()
  expect(screen.getByText('No such city.')).toBeTruthy()
  expect(document.activeElement).toBe(field('Street'))
  expect([field('Street').value, field('City').value]).toEqual(['Long Lane 5', 'Bergen'])
})

test('a fault of a field that the form does not have is not lost', async () => {
  save.mockRejectedValue(new Refused(422, [{ pointer: '#/country', detail: 'Give a country.' }]))
  show(form())
  await fillAndSave()
  expect((await screen.findByRole('alert')).textContent).toContain('The address was refused. Give a country.')
})

test('a double click saves once', async () => {
  let finish: (value: unknown) => void = () => undefined
  save.mockReturnValue(new Promise((resolve) => (finish = resolve)))
  show(form())
  await userEvent.type(field('City'), 'Bergen')
  await userEvent.dblClick(screen.getByRole('button', { name: 'Save address' }))
  await userEvent.type(field('City'), '{Enter}')
  expect(save).toHaveBeenCalledOnce()
  finish(undefined)
  expect(await screen.findByText('Address saved.')).toBeTruthy()
})

test('a second submit past the button does not save again', async () => {
  save.mockReturnValue(new Promise(() => undefined))
  show(form())
  await userEvent.type(field('City'), 'Bergen')
  const whole = field('City').form as HTMLFormElement
  fireEvent.submit(whole)
  await vi.waitFor(() => {
    expect(save).toHaveBeenCalled()
  })
  fireEvent.submit(whole)
  await act(() => new Promise((done) => setTimeout(done, 20)))
  expect(save).toHaveBeenCalledOnce()
})

test('a newer version can be loaded, and until then the typed text stays', async () => {
  save.mockRejectedValue(new Refused(412))
  loadNewer.mockResolvedValue({ street: 'New Lane 6', city: 'Oslo' })
  show(form())
  await fillAndSave()
  expect(await screen.findByText('Somebody changed this in the meantime')).toBeTruthy()
  expect(field('City').value).toBe('Bergen')
  await userEvent.click(screen.getByRole('button', { name: 'Load the newer version' }))
  await vi.waitFor(() => {
    expect(field('City').value).toBe('Oslo')
  })
  expect(screen.queryByRole('alert')).toBeNull()
})

test('a field that the newer version leaves empty is emptied', async () => {
  save.mockRejectedValue(new Refused(412))
  loadNewer.mockResolvedValue({ city: 'Oslo' })
  show(form())
  await fillAndSave()
  await userEvent.click(await screen.findByRole('button', { name: 'Load the newer version' }))
  await vi.waitFor(() => {
    expect([field('City').value, field('Street').value]).toEqual(['Oslo', ''])
  })
})

test('the newer version can be asked for again when it did not come', async () => {
  save.mockRejectedValue(new Refused(412))
  loadNewer.mockRejectedValue(new Error('The server cannot be reached.'))
  show(form())
  await fillAndSave()
  await userEvent.click(await screen.findByRole('button', { name: 'Load the newer version' }))
  expect(await screen.findByText('The server cannot be reached.')).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Load the newer version' })).toBeTruthy()
  expect(field('City').value).toBe('Bergen')
})

test('text typed while the last one is saved stays in the form', async () => {
  let finish: (value: unknown) => void = () => undefined
  save.mockReturnValue(new Promise((resolve) => (finish = resolve)))
  show(form(true))
  await fillAndSave()
  await userEvent.type(field('City'), ' next')
  finish(undefined)
  expect(await screen.findByText('Address saved.')).toBeTruthy()
  expect(field('City').value).toBe('Bergen next')
})

test('a form that asks for it is empty after saving', async () => {
  save.mockResolvedValue(undefined)
  show(form(true))
  await fillAndSave()
  expect(await screen.findByText('Address saved.')).toBeTruthy()
  expect(field('City').value).toBe('')
})

test('a fault found in the browser sends nothing and moves the focus there', async () => {
  show(form())
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
  expect(await screen.findByText('Write the city.')).toBeTruthy()
  await vi.waitFor(() => {
    expect(document.activeElement).toBe(field('City'))
  })
  expect(save).not.toHaveBeenCalled()
})

function Stored({ answer }: { answer: (values: Address) => Address }) {
  const [known, setKnown] = useState<Address>({ street: 'Long Lane 5', city: 'Bergen' })
  const store = async (values: Address) => {
    await save(values)
    setKnown(answer(values))
    await new Promise((shown) => setTimeout(shown, 20))
  }
  return (
    <>
      <button
        onClick={() => {
          setKnown({ street: 'New Lane 6', city: 'Oslo' })
        }}
      >
        Somebody else saves
      </button>
      <FormPage<Address>
        submit="Save address"
        saved="Address saved."
        initial={known}
        onSave={store}
        onLoadNewer={loadNewer}
        beside={({ changed }) => <output>{changed ? 'not saved yet' : 'all saved'}</output>}
      >
        <FormField name="street" label="Street">
          <Input />
        </FormField>
        <FormField name="city" label="City">
          <Input />
        </FormField>
      </FormPage>
    </>
  )
}

const asSent = (values: Address) => values

test('what somebody else saved is shown at once in a form nobody typed in', async () => {
  show(<Stored answer={asSent} />)
  await userEvent.click(screen.getByRole('button', { name: 'Somebody else saves' }))
  expect([field('Street').value, field('City').value]).toEqual(['New Lane 6', 'Oslo'])
})

test('what somebody else saved replaces no typed text and is not overwritten by it', async () => {
  loadNewer.mockResolvedValue({ street: 'New Lane 6', city: 'Oslo' })
  show(<Stored answer={asSent} />)
  await userEvent.type(field('City'), ' West')
  await userEvent.click(screen.getByRole('button', { name: 'Somebody else saves' }))
  expect([field('Street').value, field('City').value]).toEqual(['Long Lane 5', 'Bergen West'])
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
  expect(await screen.findByText('Somebody changed this in the meantime')).toBeTruthy()
  expect(save).not.toHaveBeenCalled()
  await userEvent.click(screen.getByRole('button', { name: 'Load the newer version' }))
  await vi.waitFor(() => {
    expect([field('Street').value, field('City').value]).toEqual(['New Lane 6', 'Oslo'])
  })
  await userEvent.type(field('City'), ' West')
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
  expect(await screen.findByText('Address saved.')).toBeTruthy()
  expect(save).toHaveBeenCalledWith({ street: 'New Lane 6', city: 'Oslo West' })
})

test('a value that the server writes in another way counts as saved', async () => {
  save.mockResolvedValue(undefined)
  show(<Stored answer={({ street, city }) => ({ street, city: city.trim() })} />)
  await userEvent.type(field('City'), ' West  ')
  expect(screen.getByText('not saved yet')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
  expect(await screen.findByText('Address saved.')).toBeTruthy()
  expect(field('City').value).toBe('Bergen West')
  expect(screen.getByText('all saved')).toBeTruthy()
})

test('the answer to a save leaves alone what was typed after it', async () => {
  let finish: (value: unknown) => void = () => undefined
  save.mockReturnValueOnce(new Promise((resolve) => (finish = resolve)))
  show(<Stored answer={({ street, city }) => ({ street: `${street} A`, city })} />)
  await userEvent.click(screen.getByRole('button', { name: 'Save address' }))
  await userEvent.type(field('City'), ' West')
  finish(undefined)
  await vi.waitFor(() => {
    expect(field('Street').value).toBe('Long Lane 5 A')
  })
  expect(field('City').value).toBe('Bergen West')
  expect(screen.getByText('not saved yet')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: /Save address$/ }))
  await vi.waitFor(() => {
    expect(save).toHaveBeenLastCalledWith({ street: 'Long Lane 5 A', city: 'Bergen West' })
  })
})
