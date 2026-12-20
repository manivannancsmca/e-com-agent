# Documentation

The documentation package of the Autonomous E-Commerce Operations Agent. Start with the
[architecture](01-architecture.md); the [main README](../README.md) gets the system running in a few commands.

Diagrams are written in Mermaid, so they live next to the text and change with it. GitHub, GitLab and IntelliJ show
them as pictures; in VS Code install a Mermaid preview extension (for example "Markdown Preview Mermaid Support").
The one exception is the hand-drawn [AI chat API flow](diagrams/README.md): a draw.io file, with a picture of every
page.

## Contents

| # | Document | What is in it |
|---|---|---|
| 0 | [Implementation plan](00-implementation-plan.md) | Milestones, decisions and their reasons, risks |
| 1 | [Architecture](01-architecture.md) | Services, how they talk, security model, reliability, observability |
| 2 | [Databases](02-databases.md) | Relationship diagrams of every database, Redis keys |
| 3 | [REST API](03-rest-api.md) | Every endpoint and who may call it, conventions, the streaming chat |
| 4 | [Kafka events](04-kafka-events.md) | Topics, producers and consumers, envelope, every payload field, outbox, duplicates, dead letters |
| 5 | [Agent workflow](05-agent-workflow.md) | One chat message step by step, tools, confirmations, guards, memory, failures, streaming |
| 6 | [RAG flow](06-rag-flow.md) | Policy upload, versions, hybrid retrieval, how results are used, retrieval quality |
| 7 | [Refund workflow](07-refund-workflow.md) | Workflow 1: rules, flow, states, through the assistant, safety of the money |
| 8 | [Replacement workflow](08-replacement-workflow.md) | Workflow 2: delay → alternatives → offer → confirmation → swap |
| 9 | [Configuration, running and testing](09-operations-and-testing.md) | Docker Compose, Flyway scripts, configuration, automated tests, end-to-end testing |
| 10 | [AI chat rate limits, token usage and budgets](10-ai-usage-budgets.md) | Per-customer limits checked before the model, reservation and settling, token tracking and cost, configuration, API, metrics |
| 11 | [Model serving and load tests](11-model-serving-and-load-tests.md) | Ollama or a GPU server (vLLM), the tokens of one message and where to save them, k6 load tests, results on this machine, sizing a GPU server |
| 12 | [Qdrant](12-qdrant.md) | A second vector database next to pgvector, to learn from: connect, store, search, compare |
| 13 | [Product-catalog MCP server](13-mcp-server.md) | The Inventory service's MCP server: tools, resources, prompts, connecting a client, how the agent uses it, security |
| 14 | [Kubernetes deployment of the AI platform](14-kubernetes-ai-deployment.md) | Corrections to the Kubernetes/AI requirement, architecture, Ollama and Qdrant decisions, two clusters, HPA and KEDA, sizing, security, monitoring, changing a model, asynchronous ingestion design (Phase 6), AWS migration |
| | [Kubernetes (Kind) README](../kubernetes/README.md) | Create the clusters, build and deploy with PowerShell, test Ollama, Qdrant, RAG, chat, KEDA and HPA, backup and restore, troubleshooting |
| | [AI chat API flow diagrams](diagrams/README.md) | Hand-drawn draw.io diagrams: the whole chat from message to answer, one page per tool, the Confirm button |
| | [Centralized logging](../monitoring/README.md) | Grafana Loki, Alloy and Grafana: start and stop, getting logs from local and Docker services, the dashboard, LogQL, the LoggingAspect, retention, troubleshooting, security, limits |
| | [Milestone reports](milestones/) | What each milestone built, how it was verified, known gaps |
| | [Frontend README](../frontend/README.md) | The web app: structure, conventions, recipes for junior developers |

## BRD section 12 deliverables

| Deliverable | Where |
|---|---|
| 1. Microservices architecture diagram | [01-architecture.md](01-architecture.md) |
| 2. Database relationship diagrams | [02-databases.md](02-databases.md) |
| 3. REST API documentation | [03-rest-api.md](03-rest-api.md), and the Swagger UI for all services on the gateway, http://localhost:8080/swagger-ui.html (generated from the code) |
| 4. Kafka topic and event documentation | [04-kafka-events.md](04-kafka-events.md) |
| 5. Spring AI agent workflow diagram | [05-agent-workflow.md](05-agent-workflow.md) |
| 6. RAG ingestion and retrieval flow | [06-rag-flow.md](06-rag-flow.md) |
| 7. Refund workflow diagram | [07-refund-workflow.md](07-refund-workflow.md) |
| 8. Replacement workflow diagram | [08-replacement-workflow.md](08-replacement-workflow.md) |
| 9. Docker Compose configuration | [`docker-compose.yml`](../docker-compose.yml), explained in [09](09-operations-and-testing.md#docker-compose) |
| 10. Flyway migration scripts | `*/src/main/resources/db/migration` and `db/seed`, listed in [09](09-operations-and-testing.md#flyway-migrations) |
| 11. Application configuration examples | [`.env.example`](../.env.example), each service's `application.yml`, examples in [09](09-operations-and-testing.md#configuration) |
| 12. Unit and integration tests | `*/src/test`, `frontend/src/**/*.test.js`, listed in [09](09-operations-and-testing.md#automated-tests) |
| 13. Local development and startup instructions | [main README](../README.md#run-locally), [frontend README](../frontend/README.md) |
| 14. End-to-end testing instructions | [09](09-operations-and-testing.md#end-to-end-testing), smoke tests in [`scripts/`](../scripts/) |
| 15. Implementation report for each milestone | [milestones/](milestones/): [M1](milestones/M1-report.md), [M2](milestones/M2-report.md), [M3](milestones/M3-report.md), [M4](milestones/M4-report.md), [M5](milestones/M5-report.md) |
