# Cartwise: web frontend

The web app for the e-commerce platform. Customers browse products, place orders, ask for refunds and chat
with the AI assistant, which can also offer replacements for delayed items and cancel orders (always after the
customer presses Confirm). Supervisors approve refunds and answer the chats the assistant hands to a person. Admins move orders through
fulfilment. Everyone signed in
reads their notifications; supervisors and admins share an inbox with refund approvals and escalations.

The app only displays data and sends requests. **Every business rule (prices, stock, refund eligibility,
approvals, who may see what) is enforced by the backend.** Never copy such a rule into the frontend as the
only check.

## Tech stack

| Tool                                      | What it does here                                                      |
| ----------------------------------------- | ---------------------------------------------------------------------- |
| [React 19](https://react.dev)             | UI components (JavaScript, no TypeScript)                              |
| [Vite](https://vite.dev)                  | Dev server, production build, API proxy                                |
| [Tailwind CSS 4](https://tailwindcss.com) | Styling with utility classes (one small CSS file for the brand colour) |
| [React Router](https://reactrouter.com)   | Page addresses such as `/orders/ORD-1001`                              |
| [oxlint](https://oxc.rs)                  | Finds bugs and bad patterns (`npm run lint`)                           |
| [Prettier](https://prettier.io)           | Formats the code the same way for everyone (`npm run format`)          |
| [Vitest](https://vitest.dev)              | Unit tests (`npm test`)                                                |

No other libraries: we use `fetch` for HTTP and React's own state and context for data.

## Getting started

You need **Node.js 22.22 or newer** (`node --version`) and the backend running: follow "Run locally" in the
[main README](../README.md). The app talks to the API gateway on `http://localhost:8080`.

```bash
cd frontend
cp .env.example .env     # first time only: local settings
npm install              # first time, and whenever package.json changes
npm run dev              # starts the app on http://localhost:5173
```

Sign in with a sample account from the main README (all passwords are `Password123!`):
`alice@example.com` (customer), `supervisor@example.com`, `admin@example.com`.

## Scripts

| Command           | What it does                                                       |
| ----------------- | ------------------------------------------------------------------ |
| `npm run dev`     | Development server with instant reload on save                     |
| `npm run build`   | Production build into `dist/`                                      |
| `npm run preview` | Serves the `dist/` build locally on `http://localhost:4173`        |
| `npm run lint`    | Checks the code for problems                                       |
| `npm run format`  | Formats all files (run it before you commit)                       |
| `npm test`        | Runs the unit tests once (`npm run test:watch` keeps them running) |

Before you open a pull request: `npm run format && npm run lint && npm test && npm run build`.

## Environment settings (.env)

All settings live in `.env`, which is git-ignored. `.env.example` lists every setting with an explanation.
Restart `npm run dev` after changing `.env`.

| Variable               | Example                 | Used for                                                             |
| ---------------------- | ----------------------- | -------------------------------------------------------------------- |
| `VITE_APP_NAME`        | `Cartwise`              | Name in the navigation bar and browser tab                           |
| `VITE_API_BASE_URL`    | `/api/v1`               | **Required.** Start of every API address                             |
| `VITE_API_TIMEOUT_MS`  | `30000`                 | How long to wait for a normal API answer                             |
| `VITE_CHAT_TIMEOUT_MS` | `300000`                | How long to wait for the AI assistant                                |
| `API_GATEWAY_URL`      | `http://localhost:8080` | **Required for `npm run dev`.** Where the dev server forwards `/api` |

Rules:

- Variables starting with `VITE_` end up in the JavaScript sent to the browser. **Never put secrets in them.**
- Read settings only through [src/config.js](src/config.js), never with `import.meta.env` elsewhere.
- A new setting goes into three places: `.env.example` (with a comment), `src/config.js`, and this table.

## Project structure

```text
frontend/
├── .env.example          every setting, with explanations (copy to .env)
├── vite.config.js        dev server, API proxy, plugins
├── index.html            the single HTML page; React fills <div id="root">
└── src/
    ├── main.jsx          starting point: router + providers around <App>
    ├── App.jsx           page layout and the list of routes (add new pages here)
    ├── index.css         loads Tailwind and sets the brand colour (see "Look and feel")
    ├── config.js         settings from .env
    ├── constants.js      fixed values shared by several files (roles, statuses, limits)
    ├── api/              one file per backend service; the ONLY place that calls the backend
    │   ├── httpClient.js     fetch wrapper: base URL, token, timeout, error handling
    │   ├── authApi.js        user service: sign-in, registration
    │   ├── userApi.js        user service: profile, user administration
    │   ├── catalogApi.js     inventory service: products, categories, stock
    │   ├── orderApi.js       order service: orders
    │   ├── refundApi.js      order service: refunds, supervisor approvals
    │   ├── policyApi.js      policy service: policy search
    │   └── assistantApi.js   agent service: AI chat, your own AI usage, escalated chats (staff), AI budgets (admins)
    ├── context/          data shared by the whole app
    │   ├── AuthContext.jsx   who is signed in: useAuth()
    │   └── CartContext.jsx   the shopping cart: useCart()
    ├── hooks/
    │   └── useApiData.js     loads data when a page opens
    ├── components/
    │   ├── ui/               small reusable pieces: Button, Card, Input, Alert, StatusBadge, PageHeader,
    │   │                     EmptyState, Icon, ... and the shared class lists (buttonStyles.js, formStyles.js, tableStyles.js)
    │   ├── Navbar.jsx        top navigation (a menu button on small screens)
    │   ├── AuthCard.jsx      the box around the sign-in and registration forms
    │   ├── ProtectedRoute.jsx  guards a group of routes: signed-in users only, optionally certain roles
    │   └── <feature>/        bigger pieces used by one feature (admin/, orders/, approvals/, assistant/, escalations/, products/)
    ├── pages/            one component per page (route)
    │   └── admin/            the admin pages: users, a customer's AI budget, catalog products, categories
    └── utils/            plain helper functions (formatting, token storage, chat session id, product and budget forms)
```

Where does new code go?

- Calls a backend endpoint: a function in `src/api/<service>Api.js`.
- A whole new screen: `src/pages/` (admin screens in `src/pages/admin/`) plus a `<Route>` in `App.jsx`.
- A piece of UI used in several places: `src/components/ui/`.
- A piece of UI for one feature that makes a page file too long: `src/components/<feature>/`.
- A function without React (formatting, calculations): `src/utils/`, with a test next to it.

## How it works

### From a page to the backend

```text
Page or component
  → function in src/api/orderApi.js          getOrder('ORD-1001')
  → httpClient.js                            GET /api/v1/orders/ORD-1001 + "Authorization: Bearer <token>"
  → Vite dev server (proxy)                  forwards /api/... to API_GATEWAY_URL
  → API gateway :8080                        checks the token and rate limits, picks the service
  → order-service :8082                      checks permissions, answers with JSON
```

Because the browser only talks to the Vite server (the same address as the page), the backend needs no CORS
setup in development. Pages never call `fetch` directly: they call the functions in `src/api/`.

### Sign-in and roles

1. `LoginPage` calls `login()` from `useAuth()`. It sends email and password to `/auth/login` and saves the
   returned token in `localStorage` ([utils/tokenStorage.js](src/utils/tokenStorage.js)). Then it loads
   the user's profile (`/users/me`), which includes the roles.
2. `httpClient` adds the token to every request.
3. When the backend refuses the token (it expired after 60 minutes, or the user service restarted), the
   user is signed out and sent to the sign-in page.
4. `App.jsx` puts the routes in groups: everyone, signed-in users, customers, supervisors and admins,
   admins. Each group is guarded by one `<ProtectedRoute>`, and `hasRole()` hides buttons the user cannot
   use. **This is only for a clean screen.** The backend checks every request again, so hiding a page or
   a button is never the security measure.

Roles: `CUSTOMER`, `SUPERVISOR`, `ADMIN` (see [src/constants.js](src/constants.js)).

### Loading data when a page opens: `useApiData`

```jsx
const { orderNumber } = useParams();
const {
  data: order,
  isLoading,
  error,
  reload,
} = useApiData(
  () => getOrder(orderNumber), // what to load
  [orderNumber], // load again when this changes (the linter checks the list)
);

if (isLoading) return <LoadingSpinner />;
if (error) return <ErrorAlert error={error} />;
return <h1>Order {order.orderNumber}</h1>;
```

Call `reload()` to load again, for example after the user changed something.

### Sending data when the user acts: an event handler

Saving, approving, placing an order: write an `async` function with `try / catch / finally`:

```jsx
const [isSaving, setIsSaving] = useState(false);
const [error, setError] = useState(null);

async function handleSubmit(event) {
  event.preventDefault(); // stop the browser from reloading the page
  setIsSaving(true);
  setError(null);
  try {
    await updateMyProfile(fullName);
    // show success, go to another page, reload data...
  } catch (saveError) {
    setError(saveError);
  } finally {
    setIsSaving(false);
  }
}
```

Disable the button while `isSaving` is true, so a double click cannot send the request twice.

### Errors

Every API function throws an `ApiError` ([api/httpClient.js](src/api/httpClient.js)) with:

- `message`: text for the user, written by the backend (for example "Only 2 left.")
- `code`: a stable code such as `INSUFFICIENT_STOCK`. Use it in `if` statements, never the message
- `fieldErrors`: which form fields the backend rejected
- `correlationId`: the reference the backend writes in every log line of that request

Show any error with `<ErrorAlert error={error} />`. It shows nothing when `error` is null, and includes the
reference so support can find the request in the logs.

### The streamed assistant answer

The assistant can take a minute, so `sendChatMessage` asks for the answer as server-sent events
(`Accept: text/event-stream`) through `httpClient.postEventStream`. While the assistant works, the backend
sends `progress` events ("Looking up the order") and the page shows the latest one under the spinner. The
answer comes in one `reply` event at the end, with the same fields as a normal JSON answer. It is not
sent word by word, because the backend checks the whole answer before the customer may see any of it.
An `error` event becomes an `ApiError` like any other error.

The browser's `EventSource` cannot send a POST body or the login token, which is why `postEventStream`
reads the stream from `fetch()` itself.

Each answer shows the tokens it used and how long it took (`AnswerStats` in `ChatMessage.jsx`), so you can
judge the AI chat. Both come from the backend: in the `reply` event for a new answer, and in the chat history
after a page refresh. The tokens cover every call to the AI model for that message, so an answer that had to
look something up uses more.

Under the chat, `MyAiUsage` shows the customer's own usage and limits (`getMyAiUsage`), folded in a plain
HTML `<details>` element. The profile page shows it unfolded (`isFolded={false}`), for customers only. The page loads it again after every message, answered or refused, so the numbers
stay current. The backend does all the counting; the page only shows its numbers.

## Recipes

### Add a backend call

1. Find the endpoint in the service's Swagger UI (links in the main README).
2. Add a function to the matching file in `src/api/`, with a one-line comment about what it returns:

   ```js
   // in src/api/policyApi.js
   /** SUPERVISOR or ADMIN. One page of policy document versions, e.g. { status: 'ACTIVE' }. */
   export function getPolicyDocuments({ status, page = 0, size = 20 } = {}) {
     return httpClient.get('/policies/documents', { params: { status, page, size } });
   }
   ```

   Wrap values from users or URLs in `encodeURIComponent` when you put them in a path.

3. Call it from a page with `useApiData` (loading) or an event handler (changing).

### Add a page

1. Create `src/pages/PolicyDocumentsPage.jsx` with a default export:
   `export default function PolicyDocumentsPage() { ... }`.
2. In `App.jsx`, put one `<Route>` line in the group of users who may open the page. Here, the
   "Supervisors and admins" group:

   ```jsx
   <Route element={<ProtectedRoute allowedRoles={[ROLES.SUPERVISOR, ROLES.ADMIN]} />}>
     <Route path="/approvals" element={<RefundApprovalsPage />} />
     <Route path="/policies" element={<PolicyDocumentsPage />} />
   </Route>
   ```

   The group's `ProtectedRoute` checks the sign-in and the roles for every page inside it.

3. Add a link in `Navbar.jsx`, shown only to the users who can open the page.

## Pages

| Address                           | Who                 | Backend endpoints used                                                                                                               |
| --------------------------------- | ------------------- | ------------------------------------------------------------------------------------------------------------------------------------ |
| `/products`, `/products/:sku`     | everyone            | `GET /inventory/products`, `/inventory/categories`                                                                                   |
| `/login`, `/register`             | everyone            | `POST /auth/login`, `/auth/register`, `GET /users/me`                                                                                |
| `/cart`                           | customers           | `POST /orders`                                                                                                                       |
| `/orders`, `/orders/:orderNumber` | signed in           | `GET /orders`, `/orders/{n}`, `/orders/{n}/refunds`, refund eligibility and request (customers), `PATCH /orders/{n}/status` (admins) |
| `/assistant`                      | customers           | `POST /agent/chat` (streamed), chat history, confirm or cancel prepared refunds, `GET /agent/usage/me` (your usage)                  |
| `/help`                           | signed in           | `POST /policies/search`                                                                                                              |
| `/approvals`                      | supervisors, admins | `GET /refunds/approvals`, approve, reject                                                                                            |
| `/escalations`                    | supervisors, admins | `GET /agent/escalations` (open or closed cases)                                                                                      |
| `/escalations/:escalationId`      | supervisors, admins | `GET /agent/escalations/{id}`, `POST /agent/escalations/{id}/replies`, `POST /agent/escalations/{id}/close`                          |
| `/profile`                        | signed in           | `GET` and `PUT /users/me`, `GET /agent/usage/me` (customers only: their AI usage)                                                    |
| `/admin/users`                    | admins              | `GET /users`, `PUT /users/{id}/roles`, `PATCH /users/{id}/status`, `GET /agent/usage/summaries` (customers' AI usage)                |
| `/admin/users/:userId/ai-budget`  | admins              | `GET /users/{id}`, `GET` and `PUT /agent/usage/budgets/{id}`                                                                         |
| `/admin/products`                 | admins              | `GET /inventory/products?includeInactive=true`, `DELETE /inventory/products/{sku}` (deactivates)                                     |
| `/admin/products/new`             | admins              | `GET /inventory/categories`, `POST /inventory/products`                                                                              |
| `/admin/products/:sku/edit`       | admins              | `GET` and `PUT /inventory/products/{sku}`, `GET` and `PUT /inventory/stock/{sku}`                                                    |
| `/admin/categories`               | admins              | `GET`, `POST`, `PUT`, `DELETE /inventory/categories`                                                                                 |

Admin notes:

- Deactivating a product hides it from the shop. The admin catalog still lists it (it asks for
  `includeInactive=true`, which only admins may do) with an "Inactive" badge; open it with Edit and tick
  "Active" to sell it again.
- Admins cannot remove their own ADMIN role or disable their own account (the backend refuses it too).
- Role changes and disabling take effect at the user's next sign-in; a session already open lasts until its
  token expires (at most 60 minutes).
- The Users page's "AI assistant" column shows each customer's messages today and tokens this month. The page
  loads it for all customers on the page in one request; if that fails, the list still works and a warning
  says so.
- "AI budget" (customers only, on the Users page) shows how much of each AI assistant limit a customer has used,
  and lets you change their limits or suspend the assistant for them. An empty limit uses the default shown in
  its label. Changes apply from the customer's next message. The agent service checks the limits; the page only
  shows the numbers it sends (see `docs/10-ai-usage-budgets.md`).

Supervisor notes (admins can do the same):

- The Escalations page lists the chats the AI assistant handed to a person, the one waiting longest first.
  "Read and reply" opens a case: a copy of the chat, the tools the assistant used, and the replies sent so far.
  An escalation in the supervisor inbox links to its case.
- "Send reply" sends your text to the customer as a notification and keeps the case open. "Send reply and close"
  also closes it. "Close without reply" closes it without telling the customer. A closed case takes no more
  replies; if the customer needs more help, the assistant opens a new case (see `docs/05-agent-workflow.md`).

## Look and feel

The screens use a small set of shared pieces, so every page looks the same. When you build a page, start from
these instead of writing new class lists:

| Piece                                     | Use it for                                                                 |
| ----------------------------------------- | -------------------------------------------------------------------------- |
| `PageHeader`                              | The title at the top of a page, with an optional badge, text and buttons   |
| `BackLink`                                | "Back to ..." above the title of a details page                            |
| `Card`                                    | A white box. `padded={false}` for a box that holds a table or a list       |
| `Button`, `ButtonLink`                    | `variant`: primary, secondary, success, danger, ghost. `size`: md or sm    |
| `Input`, `Select`, `TextArea`, `Checkbox` | Form fields with a label. `Input icon="search"` shows an icon in the field |
| `Alert`, `ErrorAlert`                     | Success, information, warning and error messages                           |
| `StatusBadge`                             | A coloured pill for a status (`DELIVERED`, `PENDING`, ...)                 |
| `EmptyState`                              | What to show when a list has nothing in it, with an optional button        |
| `FilterChips`                             | A row of buttons to filter a list (the product categories, approvals)      |
| `Icon`                                    | A small line icon: `<Icon name="cart" />`                                  |
| `tableStyles.js`                          | The class lists for every table (see the example at the top of the file)   |
| `layoutStyles.js`                         | The width of every page (see "Page width" below)                           |

- **Brand colour.** Classes such as `bg-brand-600` and `text-brand-700` use the brand colour, which is
  set once in `src/index.css`. To change the colour of the whole app, change that one block. Greys are
  Tailwind's `slate` colours.
- **Logo and app icon.** `public/favicon.svg` is a shopping cart in a chat bubble, in the brand colours. The
  browser tab, the navigation bar and the sign-in page all show this one file. An SVG file cannot use
  Tailwind classes, so if you change the brand colour, change the two `stop-color` values in that file too.
- **Icons.** `Icon.jsx` holds the drawing of each icon (from [Heroicons](https://heroicons.com), MIT
  licence). To add one, copy the `d` path of a 24×24 outline icon into `ICON_PATHS` and give it a name.
- **Product pictures.** Products have no photos yet, so `ProductImage` shows an emoji on a coloured
  background chosen by the product's category. Add a new category to `CATEGORY_LOOKS` there.
- **Page width.** On desktop screens (1280 pixels and wider) the navigation bar, every page and the footer
  use 80% of the window; smaller screens use the full width. It is set once, in
  `components/ui/layoutStyles.js`, so do not give a page its own width. Keep long text easy to read: give
  a paragraph `max-w-3xl`, and put cards next to each other with `grid grid-cols-1 xl:grid-cols-2`
  (without `grid-cols-1`, a wide table makes the page scroll sideways on a phone).
- **Small screens.** Check every new page at phone width (about 390 pixels, in the browser's device
  toolbar). Use Tailwind's `sm:`, `lg:` prefixes to change the layout on bigger screens. Wide tables
  scroll sideways inside their card. To hide a `Button` on small screens, wrap it in
  `<div className="hidden lg:block">`. A `className="hidden"` on the button itself does not work,
  because the button always sets its own display class.

## Coding conventions

- **JavaScript only**, function components and hooks. No class components.
- **One component per file**, default export, file named like the component (`OrderStatusForm.jsx`).
  Small helper components used only in that file may stay in it (see `OrderItemsTable.jsx`).
- **Clear names**: `isLoading`, `hasRole`, `handleSubmit` for event handlers, `orderNumber` instead of `n`.
- **Styling with Tailwind classes** in `className`. Reuse the components in `components/ui/` instead of
  copying class lists (see [Look and feel](#look-and-feel)). Do not add CSS files: `src/index.css` is the
  only one.
- **Never render HTML from the backend or the AI** (`dangerouslySetInnerHTML`). Show text as text.
- **Money**: always show it with `formatMoney(amount, currency)`. Never add up amounts in different
  currencies. Orders and refunds never contain prices or amounts: the backend calculates them. Only the
  admin catalog sets a product's price.
- **Dates**: `formatDateTime` for points in time (`orderDate`, `requestedAt`), `formatDate` for calendar
  dates (`expectedDeliveryDate`).
- **Comments explain why**, not what the code obviously does.
- Fix every lint warning. Do not disable a rule to hide a warning; ask a senior developer first.

## Tests

Tests live next to the file they test (`formatters.js` and `formatters.test.js`). See
[src/utils/formatters.test.js](src/utils/formatters.test.js) for a simple example and
[src/api/httpClient.test.js](src/api/httpClient.test.js) for replacing `fetch` with a fake one.
[src/utils/productForm.test.js](src/utils/productForm.test.js) shows how to test form-to-request
conversion, which is where small mistakes (a price sent as text, an empty row) usually hide.
Add a test for every function in `utils/` and for error handling you change in `api/`.

## Production

`npm run build` creates static files in `dist/`. Set `VITE_API_BASE_URL` before building (in `.env` or as an
environment variable of the build): its value is copied into the files.

The recommended setup serves the app and the API from one domain, so the gateway needs no CORS setup.
Example nginx configuration:

```nginx
server {
  listen 80;
  root /usr/share/nginx/html;          # the contents of dist/

  location /api/ {
    proxy_pass http://api-gateway:8080;
    proxy_read_timeout 300s;           # the AI assistant can take minutes
    proxy_buffering off;               # pass the assistant's progress events on at once (server-sent events)
  }

  location / {
    try_files $uri /index.html;        # let React Router handle addresses like /orders/ORD-1001
  }
}
```

If the app and the gateway live on different domains instead, set `VITE_API_BASE_URL` to the gateway's
full URL and allow the app's domain in the gateway's CORS settings.

## Troubleshooting

| Problem                                                               | Cause and fix                                                                                              |
| --------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------- |
| `VITE_API_BASE_URL is not set` when starting                          | No `.env` file: `cp .env.example .env`                                                                     |
| "Cannot reach the server" or "The service is not available right now" | The gateway or a service is not running. Check `curl localhost:8091/actuator/health` and start the backend |
| Signed out after restarting the backend                               | Expected in development: the user service creates a new signing key at every start                         |
| "Too many requests"                                                   | The gateway's rate limit (sign-in: about 1 per second). Wait a moment                                      |
| The assistant takes a long time                                       | The AI model runs on the CPU: 15 to 60 seconds per answer is normal. The page shows each step meanwhile    |
| A change to `.env` has no effect                                      | Restart `npm run dev`                                                                                      |
