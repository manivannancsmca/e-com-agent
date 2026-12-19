# Product-catalog MCP server

The Inventory & Catalog service (`inventory-service`, port 8083) has an **MCP server** named `product-catalog`.
MCP (Model Context Protocol) is a standard way for AI applications to find and call tools and read data. Any MCP
client can connect to it: the agent service, an IDE with an AI assistant, Claude Desktop or Claude Code, or the
MCP Inspector. The client can then look up products without anyone writing an integration for it.

The server is **read-only**. It shows the same data as the public catalog REST API (`GET /api/v1/inventory/products`,
`/categories`), using the same services, rules and error codes. It cannot change products, stock or orders.

## What it offers

MCP has four kinds of features. The server offers all four.

### Tools: what an AI model can call

Each tool answers with JSON text. Every tool has the hints `readOnly: true`, `destructive: false` and
`idempotent: true`, so clients know that calling it changes nothing.

| Tool | Arguments | Answer |
|---|---|---|
| `searchProducts` | `query` (a word from the name), `category`, `minPrice`, `maxPrice`, `page` (0–10000, default 0), `size` (1–50, default 10); all optional | `{products: [{sku, name, categoryCode, price, currency, active, inStock, availableQuantity}], page, totalPages, totalProducts}`, sorted by name |
| `getProductDetails` | `sku` | Name, description, category, price, specifications, availability (in stock, units, expected restock date) |
| `compareProducts` | `skus`: 2 to 5 SKUs | The details of each product, in the order given |
| `checkAvailability` | `sku` | `{sku, name, active, inStock, availableQuantity, expectedRestockDate}` |
| `findAlternativeProducts` | `sku`, `referencePrice` (optional), `quantity` (1–100, default 1) | In-stock products in the same category with the same key specifications and a close price, closest first. This is the same search the replacement workflow uses. |
| `listCategories` | none | `[{code, name, description}]` |

SKUs are not case-sensitive (`sku-lap-001` works).

### Resources: data a client can read by address

| URI | What |
|---|---|
| `catalog://categories` | Every category |
| `catalog://products/{sku}` | One product, like `getProductDetails` |
| `catalog://categories/{code}/products` | The active products of one category (the first 50, by name) |

All three are `application/json`. A client typically uses them to attach a product to a conversation.

### Prompts: ready-made requests a user can pick

Clients often show these as slash commands.

| Prompt | Arguments | What the model is asked |
|---|---|---|
| `find-product` | `need` (required), `maxPrice`, `category` | Recommend up to 3 in-stock products for the need, using `searchProducts` and `getProductDetails`, with facts from the tools only |
| `compare-products` | `skus` (required, separated by commas) | Compare them in a table using `compareProducts` |

### Completions: suggestions while typing

- `catalog://products/{sku}`: the SKUs starting with what was typed (`sku-lap` gives `SKU-LAP-001` … `SKU-LAP-004`).
- `catalog://categories/{code}/products`, and the `category` argument of `find-product`: the category codes.

## Errors

| What happened | What the client gets |
|---|---|
| A tool got an unknown SKU | A tool result with `isError: true` and `{"error": "PRODUCT_NOT_FOUND", "message": "Product SKU-X not found."}`. These are the same codes as the REST API. |
| `searchProducts` got an unknown category | No error: an empty list (`totalProducts: 0`), like the REST search. `listCategories` gives the codes. |
| A tool got an invalid argument | `isError: true` with `INVALID_ARGUMENT`, or `INVALID_PRICE_RANGE` when `minPrice` is above `maxPrice` |
| A prompt is asked for without its required argument (`need`, `skus`) | A JSON-RPC error `-32602` whose `data` names the argument |
| A resource does not exist | A JSON-RPC error `-32602` whose `data` is the catalog's message, e.g. "Product SKU-X not found." Spring AI reports every resource error this way. |
| Anything unexpected (e.g. the database is down) | `INTERNAL_ERROR` with a general message. The details are only in the service log. |

Tool errors are part of the result, not protocol errors, so the AI model can read them and explain them.

## The code

Everything is in `inventory-service/src/main/java/com/ecom/inventory/mcp`:

| Class | What it does |
|---|---|
| `CatalogMcpTools` | The tools: `@McpTool` methods that check their arguments and call `ProductService`, `CategoryService` and `AlternativesService` |
| `CatalogMcpResources` | The resources (`@McpResource`) and their completions (`@McpComplete`) |
| `CatalogMcpPrompts` | The prompts (`@McpPrompt`) and the completion of their `category` argument |
| `McpResults` | Turns an answer or an error into the MCP shape, in one place, for every tool and resource |

Spring AI finds the annotated methods of these beans by itself. It describes them to clients, generating the JSON
schema of each tool from the method parameters, and calls them. To add a tool, add a method to
`CatalogMcpTools`:

```java
@McpTool(name = "...", description = "What it does and when to use it; the AI model reads this.",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                idempotentHint = true, openWorldHint = false))
public CallToolResult myTool(@McpToolParam(description = "...") String sku) {
    return results.run(() -> products.getBySku(sku(sku)));
}
```

The configuration is in `inventory-service/src/main/resources/application.yml`:

```yaml
spring:
  ai:
    mcp:
      server:
        name: product-catalog
        version: 1.0.0
        protocol: STATELESS        # every request stands alone: no session to keep, any instance can answer
        type: SYNC                 # plain (blocking) methods, like the rest of the service
        instructions: >-           # sent to clients when they connect
          Read-only product catalog ...
        streamable-http:
          mcp-endpoint: /api/v1/inventory/mcp
```

The dependency is `org.springframework.ai:spring-ai-starter-mcp-server-webmvc`, and its version comes from the
Spring AI BOM in the root `pom.xml`.

## Connecting a client

The transport is **Streamable HTTP**, a single endpoint that takes JSON-RPC requests by POST:

| From | URL | Token |
|---|---|---|
| Through the gateway (normal use) | `http://localhost:8080/api/v1/inventory/mcp` | Required: `Authorization: Bearer <access token>` from `POST /api/v1/auth/login` |
| Directly (local development, other services) | `http://localhost:8083/api/v1/inventory/mcp` | None |

### MCP Inspector

```bash
npx @modelcontextprotocol/inspector
```

Choose the transport "Streamable HTTP", enter the URL, and for the gateway add the header
`Authorization: Bearer <token>`. The Inspector lists the tools, resources and prompts and can call each one.

### Claude Code

```bash
claude mcp add --transport http product-catalog http://localhost:8080/api/v1/inventory/mcp \
  --header "Authorization: Bearer <token>"
```

### VS Code (`.vscode/mcp.json`)

```json
{
  "servers": {
    "product-catalog": {
      "type": "http",
      "url": "http://localhost:8080/api/v1/inventory/mcp",
      "headers": { "Authorization": "Bearer ${input:ecom-token}" }
    }
  },
  "inputs": [
    { "id": "ecom-token", "type": "promptString", "description": "Access token", "password": true }
  ]
}
```

An access token is valid for 60 minutes (`access-token-ttl` of the User service), so log in again when the client
reports `401`. Don't put a token in a file you commit.

### curl

One POST per call. Because the server is stateless, no `initialize` call or session is needed first. The `Accept`
header must list both JSON and SSE, as the MCP specification asks; the answer is JSON.

```bash
curl -s http://localhost:8083/api/v1/inventory/mcp \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc": "2.0", "id": 1, "method": "tools/call",
       "params": {"name": "checkAvailability", "arguments": {"sku": "SKU-HP-001"}}}'
```

Other methods: `tools/list`, `resources/list`, `resources/templates/list`,
`resources/read` (`"params": {"uri": "catalog://products/SKU-LAP-001"}`), `prompts/list`, `prompts/get`,
`completion/complete`. This exact request is checked by
`CatalogMcpIntegrationTest.aToolCanBeCalledWithOnePlainHttpRequest`.

## How the agent uses it

The agent service is an MCP client of this server. Its chat tools `getProductDetails`, `searchProducts` and
`listCategories` call the MCP tools of the same names through `CatalogMcpClient`
(`agent-service/src/main/java/com/ecom/agent/downstream/CatalogMcpClient.java`).

- **Questions about the whole catalog.** The agent's `searchProducts` passes `query`, `category`, `minPrice`,
  `maxPrice` and `page` on, all optional, and asks for 5 products a page. With no filter it covers every product, so
  "how many products do you have?" is answered from `totalProducts`. The model counts pages from 1; the agent turns
  that into the server's page, which starts at 0.

- **The model never sees the MCP tools directly.** The agent uses only the MCP Java SDK (`spring-ai-mcp`), not Spring
  AI's MCP client starter, which can hand MCP tools to the model by itself. The model only sees the agent's own tools
  in `CustomerTools`. They check the arguments, hold back product texts that contain instructions for the model
  (`PromptInjectionDetector`), keep results small, and record every call in the agent execution.
- **One client, defined in code.** `ClientsConfig.productCatalogMcpClient` uses the address and timeouts of
  `clients.inventory-service` in the agent's `application.yml`. It connects on its first call, so the agent starts
  even while the Inventory service is down.
- **The same resilience as REST calls.** Every call goes through `DownstreamCall`, with the Inventory circuit breaker
  and retry. A tool error such as `PRODUCT_NOT_FOUND` counts like an HTTP 4xx: the model is told, nothing is retried,
  and the breaker is not affected (`ServiceRefusedException`). No answer, a timeout or `INTERNAL_ERROR` counts like a
  5xx: it is retried once, and the conversation goes to a human.
- **Correlation id.** The `X-Correlation-Id` header is sent with every MCP request, so one chat message can be
  followed in both services' logs.
- **No token.** The catalog is public, and the agent calls the Inventory service directly, not through the gateway.

The replacement workflow still uses the Inventory REST API for alternatives and stock holds. Those calls are part of
a business workflow, not lookups for the model.

## Security

- **Read-only, public data.** The server shows only what the public catalog API shows: products, prices, stock.
  Searches and category lists show active products only. A lookup by SKU also finds a product that is no longer
  sold, marked `active: false`, exactly as `GET /api/v1/inventory/products/{sku}` does, so a customer can still ask
  about an item ordered earlier. Stock holds and anything about customers or orders are not available. On its own port it
  needs no token, like the catalog API (`SecurityConfig`).
- **Through the gateway it needs a token.** The gateway route `/api/v1/inventory/**` asks for a valid JWT for
  everything except the public GET catalog paths, and applies the normal rate limit. `GatewaySecurityTest` checks
  that `POST /api/v1/inventory/mcp` without a token is rejected with 401.
- **Product texts are data.** Names and descriptions come from the catalog and could contain text written to trick a
  model. The server's `instructions` tell clients so. The agent also checks every product text before its model sees
  it.
- **No internal details leave the server.** Unexpected errors are logged in the service, and the client gets only
  `INTERNAL_ERROR`.
- **Limits.** Search pages have at most 50 products and page numbers go up to 10000, a comparison has at most 5
  products, a query at most 100 characters, and completions at most 20 suggestions.

## Tests

| Test | What it checks |
|---|---|
| `inventory-service/.../CatalogMcpIntegrationTest` | A real MCP client against the server, with MySQL and the sample catalog: every tool, resource, prompt and completion, the error results (including a page beyond the limit and a prompt without its required argument), and the plain-HTTP call above |
| `inventory-service/.../mcp/McpResultsTest` | Success JSON, business errors kept, internal details hidden |
| `inventory-service/.../InventoryServiceIntegrationTest.catalogCanBeFilteredByPrice` | The `minPrice`/`maxPrice` search filter, which the REST API has too |
| `agent-service/.../downstream/CatalogMcpClientTest` | How MCP answers become agent results: search arguments, pages, categories, business error, outage, retry, circuit breaker |
| `agent-service/.../AgentChatIntegrationTest` | `searchProducts` and `listCategories` in a chat: the whole catalog, the next page, a wrong price range, and product and category texts with instructions |
| `api-gateway/.../GatewaySecurityTest` | The MCP endpoint needs a token through the gateway |
