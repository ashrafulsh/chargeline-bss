# Design of the web pages

## Direction

A telephone bill that both sides of the counter can read. Staff compare amounts and dates all day, and a customer on the phone asks "why did I pay this?". So amounts, dates and reasons are the design, and everything else is quiet: a white working area, mulberry for what can be done, fine rules between rows in place of boxes.

![A list of bills with filters, states and right-aligned amounts](gallery/worklist-1440.png)

The three bars beside the name are the smallest form of the charge strip, the bar that shows how a charge was paid. The strip itself arrives with the agent workspace.

## Rules

1. Pages import components only from `web/src/ui`. ESLint refuses Ant Design, icon and chart imports anywhere else.
2. Colours, text sizes and layers exist only in `web/src/ui/theme.ts`. A test in `web/guards` finds them elsewhere.
3. Every pair of text and ground in the theme has a contrast of 4.5 to 1 or more. `theme.test.ts` computes it.
4. `good`, `warn` and `danger` mean a state, always with an icon and a word. `primary` marks an action, a link or a selection, and is never decoration.
5. The page never scrolls sideways. A wide table scrolls inside its own area.
6. Each route is its own chunk of at most 150 KiB gzipped, the frame at most 450 KiB. Charts load only on pages that show one. `npm --prefix web run bundle` checks it.

## Tokens

| Token | Value | For |
|---|---|---|
| `canvas` | `#F5F4F6` | page ground |
| `surface` | `#FFFFFF` | working area, drawers, dialogs |
| `ink` | `#241A21` | text, rule under a table head |
| `muted` | `#655A62` | second text, labels, table heads |
| `line` | `#DDD7DB` | rules between rows and areas |
| `edge` | `#8F838B` | border of a control, 3 to 1 against its ground |
| `primary` | `#7A1F4E` | actions, links, selection |
| `primaryDeep` | `#5C143A` | the same under the pointer |
| `primaryTint` | `#F7EDF2` | ground of the open row |
| `good`, `warn`, `danger` | `#1F6B45`, `#8A5200`, `#B3261E` | states |

Text is IBM Plex Sans, wide money tables are IBM Plex Sans Condensed, both served from our own address. Text sizes are 13, 14, 16, 20 and 28 px, spaces 4, 8, 12, 16, 24 and 40 px.

## Parts

Start the gallery with `npm --prefix web run gallery` and open <http://127.0.0.1:21040/dev/ui>. It shows every part in every state with difficult data. It is not in the production build.

| Part | For |
|---|---|
| `AppFrame` | header with the operator, menu by task, working area |
| `PublicFrame` | header and one narrow column, for the login page and self-care |
| `Account` | who is signed in, and the way out. It says so when signing out failed |
| `PageHeader` | title and the one main action of a page |
| `DataTable` | a list with typed columns; sort, page and open row live in the address |
| `FilterBar` | filters in the address; waits 300 ms after the last key, or for Enter where only a whole name finds something |
| `StateView` | loading, empty, failed, not allowed, old data |
| `FormPage`, `FormField` | a form that shows the server's faults at their fields |
| `FormRows` | rows of the same fields in a form, to add and remove |
| `QuantityInput` | data, time or messages with a unit; the form holds the smallest unit |
| `ConfirmAction` | only for what cannot be undone or interrupts another person; `safe` where nothing is lost |
| `LeaveGuard` | asks before a page with unsaved text is left |
| `LinkButton` | a button that leads to a page, and opens in a new tab like every link |
| `ChoiceList`, `OneOf` | several choices or exactly one, each with one line that explains it |
| `Changes` | the fields of a change with the value before and after |
| `StatusTag`, `Amount`, `When`, `IdText` | one value, shown the same everywhere |
| `PartBoundary` | a part that fails does not take the page with it |

![States of a page on a phone](gallery/states-390.png)

![A form after the server refused it](gallery/refused-form-1440.png)

![A confirmation that names the object and the effect](gallery/confirmation-1440.png)

## Refused forms

`FormPage` reads a problem document (RFC 9457). For status 422 it expects one entry per fault:

```json
{
  "title": "Unprocessable Content",
  "status": 422,
  "detail": "Two fields need a change.",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "errors": [{ "pointer": "#/street", "detail": "This street does not exist in Bergen." }]
}
```

`pointer` is a JSON pointer into the request body. A fault without a matching field joins the message above the form. Status 412 means that somebody else saved first; the form then offers the newer version and keeps the typed text until it is taken.

## Add a part

1. Look in the gallery first. A new part needs a case that no part covers.
2. Write its test in `web/src/ui`, see it fail, then write the part and export it from `index.ts`.
3. Add it to `web/src/gallery/Gallery.tsx` in every state, with a long name, another script, a large and a negative amount, and an unknown state.
4. Run `scripts/gallery.sh --update`. It takes the pictures in a pinned browser container, so they are the same on every machine. Look at each changed picture before you commit it.

`scripts/check.sh` compares the pictures, checks each page with axe and refuses a request to another address.
