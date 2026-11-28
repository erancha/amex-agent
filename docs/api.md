# API endpoints

This document details every route behind the entry points that
[Architecture](architecture.md#the-parts) summarizes: who may call it, what it takes and answers,
and its limits. Callers reach the `amex-agent` replicas over A2A, and people reach them through
the statements page; both pass through the `edge` service, which serves no route of its own and
passes each one on to a replica. The work no request waits on is in
[Workers' responsibilities and flows](workers.md).

## Agent HTTP API (`amex-agent` service)

Spring MVC controllers under `src/main/java/com/erancha/amexagent/`: `a2a/A2AEndpoint.java` and
`a2a/AgentCardEndpoint.java` for A2A, `statements/StatementsEndpoint.java` and
`statements/AuthConfigEndpoint.java` for the statements page. The Agent Card, the page, its
sign-in configuration and the probe are open; every other route needs the credentials its section
names.

### A2A

The skill's endpoint and the card that advertises it, on the hand-written transport over the
official a2a-java library; [A2A contract](a2a-contract.md) holds the protocol, the methods and the
errors.

- `POST /` — the JSON-RPC endpoint, with SSE streaming, for a registered caller acting for a
  signed-in person ([Transport](a2a-contract.md#transport),
  [Authentication](a2a-contract.md#authentication)).
- `GET /.well-known/agent-card.json` — the Agent Card, open to anyone and publicly cacheable for
  an hour ([Agent Card](a2a-contract.md#agent-card)).

### The statements page

The statements page's own API, `/api/statements`, takes the person's token alone, issued to this
agent's own client (`APP_AUTH_CLIENT_ID`), and acts only on the folder of that person's Google
account id ([One folder per person](architecture/statements.md#one-folder-per-person)). Without an
acceptable token it answers 401 with `WWW-Authenticate: Bearer`, and each refusal is a problem
document ([Refusal types](#refusal-types)). What the page does with these routes, and when an upload
is refused, is in [The statements page](architecture/statements.md#the-statements-page).

- `/statements.html` — the page itself, a static file built from `frontend/` that no controller
  declares; open.
- `/landing.css` and `/favicon.svg` — the stylesheet of the page's signed-out landing card,
  shared byte for byte with the author's other apps, and the tab's icon; static files, open.
- `GET /api/auth/config` — this agent's Google client id for the page, `clientId`; open, and
  `null` when the agent runs with authentication off.
- `GET /api/statements` — the person's statement files: `fileName`, `sizeBytes`, `modified`.
- `POST /api/statements` — takes the multipart part `file`; 201 with the stored file; 400 for a
  refused file, 413 over the 5 MB upload limit.
- `DELETE /api/statements/{fileName}` — 204; 400 when no listed statement has that name.

#### Refusal types

A refusal is a problem document: `type` names the refusal, `title` and `status` are the HTTP ones,
`detail` is the English cause for logs and curl, and each field below sits beside them and names
what the page's own wording mentions; no other field is sent. The page shows its own text per
`type`, in the language the person chose, and not `detail`, which only a `type` the page does not
know brings into view, quoted inside the page's own sentence (`refusals.unknown`); an answer without
a `detail` is worded by its status (`refusals.noDetail`). The parse error of an unreadable file and
the reason a folder file is unusable stay in `detail`.

| `type` | Status | Fields | When |
| --- | --- | --- | --- |
| `not-a-pdf` | 400 | `file` | the upload does not start like a PDF |
| `unreadable-statement` | 400 | `file` | the upload does not parse as an Amex statement |
| `month-covered` | 400 | `month`, `file` | a stored `file` already covers the upload's `month` |
| `folder-unusable` | 400 | `file` | another `file` in the folder cannot be used, so the month cannot be checked |
| `no-such-statement` | 400 | `file` | a delete names a file that is not listed |
| `file-too-large` | 413 | none | the file is over the 5 MB limit |
| `bad-upload` | 400 | none | no file in the multipart part `file`, or the part has no file name |
| `not-signed-in` | 401 | none | the token is missing, expired, forged or issued to another client |

A failure the agent does not expect, such as a write to the statements folder that the disk refuses,
answers 500 without a `detail`: its cause can name server paths, so it is only in the server log,
and the page names the status alone.

### Probes

- `/actuator/health` — Spring Boot's health probe, which no controller of the agent declares.
  The Compose healthchecks and `deploy.sh` call it; open.
