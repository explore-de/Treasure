# Treasure 💻

```
████████╗██████╗ ███████╗ █████╗ ███████╗██╗   ██╗██████╗ ███████╗    
╚══██╔══╝██╔══██╗██╔════╝██╔══██╗██╔════╝██║   ██║██╔══██╗██╔════╝    
   ██║   ██████╔╝█████╗  ███████║███████╗██║   ██║██████╔╝█████╗      
   ██║   ██╔══██╗██╔══╝  ██╔══██║╚════██║██║   ██║██╔══██╗██╔══╝      
   ██║   ██║  ██║███████╗██║  ██║███████║╚██████╔╝██║  ██║███████╗    
   ╚═╝   ╚═╝  ╚═╝╚══════╝╚═╝  ╚═╝╚══════╝ ╚═════╝ ╚═╝  ╚═╝╚══════╝  
```

**Device management for organizations.**

Track hardware inventory, assign devices to members, and keep an audit trail of who
changed what and when.

---

## Features ✨

- **Inventory** — devices with detailed specs: model, CPU, RAM, storage, serial number, age, location, damage notes
- **Assignment** — assign a device to a member; status and pickup time update accordingly. Bulk assign, unassign and delete supported
- **History** — every change is recorded with field name, old value, new value, actor and timestamp
- **Search & filters** — filter the device list by field
- **Delete** — removes a device together with its history; there is no soft delete yet
- **Members** — everyone who can hold a device, linked to their sign-in identity (Keycloak in dev, Entra ID on the stand), with the devices they currently hold. Admins can add a person before their first sign-in; everyone can edit their own name, email and phone
- **Roles** — an admin (role `admin`) changes data; everyone else who is signed in reads everything and edits only their own profile
- **API keys & MCP** — admins create personal API keys at `/tokens`; an MCP server at `/mcp` lets an AI assistant list, create, change and assign devices as that admin
- **Dashboard** — landing page with an overview
- **English and German** — pages follow the browser language (English when it is neither); the account panel switches and remembers the choice in a cookie

---

## Tech Stack 🛠️

| Layer | Choice |
|---|---|
| Language | Java 25 |
| Framework | Quarkus 3.40.1.1 |
| Web / UI | Renarde 3.1.10 (server-side rendering with Qute) |
| Persistence | Hibernate ORM with Panache, repository pattern |
| Database | PostgreSQL, schema managed by Flyway |
| Auth | OIDC authorization-code flow: Keycloak Dev Services in dev and test, Microsoft Entra ID on the stand; Keycloak Admin REST Client for the dev bootstrap only |
| MCP | Quarkus MCP Server (`quarkus-mcp-server-http`) at `/mcp`, authenticated with personal API keys instead of the OIDC login |
| Extras | SmallRye Health |
| Testing | JUnit 5, REST Assured, Mockito, JaCoCo |

---

## Quick Start 🚀

**Prerequisites:** JDK 25 and Docker — Quarkus Dev Services provisions PostgreSQL
and Keycloak for you.

```shell
cd app.treasure.treasure-app
./mvnw quarkus:dev
```

The app comes up on <http://localhost:8080>. No manual database or Keycloak setup
needed; Flyway migrates the schema on boot.

### Dev credentials

| Username | Password | Roles |
|---|---|---|
| `admin` | `password` | admin |
| `maria` | `password` | admin |
| `thomas` | `password` | none (reads only) |

### Dev endpoints

| URL | What |
|---|---|
| <http://localhost:8080/q/dev/> | Quarkus Dev UI |
| <http://localhost:8080/q/health> | Health checks |

---

## Data Model 🧩

```mermaid
erDiagram
    MEMBER |o--o{ DEVICE : "assigned"
    DEVICE ||--o{ DEVICE_HISTORY : "logged in"
    MEMBER |o--o{ DEVICE_HISTORY : "acted on"
    MEMBER ||--o{ MCP_TOKEN : "owns"
    TAG |o..o{ DEVICE : "names the group of"
```

`TAG` holds every group name ever saved, so a group survives after the last
device leaves it. `Device.deviceGroup` is a plain string matched by name; there is
no foreign key to `TAG`. `Member.invited_by_member_id` records which admin added a
member on the Members page. `MCP_TOKEN` stores only the SHA-256 hash of an API key
and an optional expiry. A key acts as its owner as they are now: it is refused once
it has expired, or when the owner is deactivated, is no longer an admin, or has not
signed in to Treasure for 30 days (`TREASURE_API_KEYS_SIGN_IN_MAX_AGE`), which is
what ends the keys of someone disabled in Entra. `Device.createdOn`, `deviceAge`
(purchase date) and `deviceModelDate`
(model year) are a timestamp, a date and an integer since `V1.0.4`; that migration kept
the old free-text values in `*_legacy` columns, to be dropped once the stand data has
been checked. Full column list: `src/main/resources/db/migration`.

---

## Project Structure 📁

```
app.treasure.treasure-app/
└── src/main/java/app/treasure/
    ├── dashboard/     api — overview page
    ├── device/        api · domain · filter · repository · service — devices, assignment and history
    ├── mcp/           api · domain · repository · security · service · tools — API keys and the MCP server
    ├── member/        api · domain · repository · service — members and the devices they hold
    └── shared/        bootstrap · domain · repository · security · template · util
```

Packages are organized by feature, not by layer. Inside a feature: `api/` controllers,
`domain/` entities, `filter/` list filtering, `repository/` data access, `service/`
business logic. Small view models are records nested in the controller that renders
them (`MemberRow`, `GroupCount`); there is no separate DTO package.

Migrations live in `src/main/resources/db/migration` — never edit an applied migration,
always add a new versioned file.

### Routes

Authentication is required everywhere; every `POST` under `/devices` and the
`/tokens` and `/members/new` pages need the `admin` role.
`GET /` is the dashboard.

| Method | Path | What |
|---|---|---|
| `GET` | `/devices` | list; filter with query parameters such as `name`, `status`, `assignedTo`, `group`, `model`, `serial` |
| `GET` | `/devices/new` | create form |
| `GET` | `/devices/{id}/edit` | edit form with the device's history; read-only unless you are an admin |
| `POST` | `/devices/create` | create |
| `POST` | `/devices/{id}/update` | update |
| `POST` | `/devices/{id}/assign`, `/devices/{id}/unassign` | single-device actions; called by htmx, return the swapped table row |
| `POST` | `/devices/{id}/delete` | delete |
| `POST` | `/devices/assign-many`, `/unassign-many`, `/delete-many` | bulk actions; the Members page uses the first two with `redirectUrl=/members` |
| `GET` | `/members` | everyone who can hold a device and what they hold |
| `GET`, `POST` | `/members/new`, `/members/create` | admins add a member before their first sign-in |
| `GET`, `POST` | `/members/{id}/edit`, `/members/{id}/update` | change a member: admins any, everyone else only themselves (`/members/me` redirects there) |
| `GET`, `POST` | `/tokens`, `/tokens/{id}/revoke` | an admin's personal API keys for the MCP endpoint |
| `POST` | `/language` | switch the page language (`lang=en` or `lang=de`), then back to `redirectUrl` |
| MCP | `/mcp` | Streamable HTTP MCP server; `Authorization: Bearer trs_…` with a key from `/tokens` |

---

## Development 🧑‍💻

```shell
./mvnw quarkus:dev              # dev mode with live reload
./mvnw test                     # run tests
./mvnw test -Dtest=ClassName    # run a single test class
./mvnw verify                   # tests + JaCoCo report (what CI runs)
./mvnw formatter:validate       # check formatting (bound to every build)
./mvnw formatter:format         # apply formatting
./mvnw package                  # build target/quarkus-app/quarkus-run.jar
```

**House rules** — see [CONTRIBUTING.md](CONTRIBUTING.md):

- Branches: `feature/`, `fix/`, `refactor/`, `docs/`
- Commits and PR titles use Gitmoji: `✨ (device): Add assignment filter`
- Format before pushing, keep tests green, rebase on `main`
- SLF4J instead of `System.out.println`, records for small view models
- CSS variables like `var(--treasure-primary)`, no hardcoded colors

---

## Deploying to a stand 🚀

The packaged app (`./mvnw package`, then `java -jar target/quarkus-app/quarkus-run.jar`)
runs with the `prod` profile and signs people in through **Microsoft Entra ID**.
No demo users or demo members are created there; a person's `Member` row is
created automatically the first time they sign in.

Environment variables the stand needs:

| Variable | What |
|---|---|
| `ENTRA_TENANT_ID` | the directory (tenant) id of the company tenant |
| `ENTRA_CLIENT_ID` | the application (client) id of the app registration |
| `ENTRA_CLIENT_SECRET` | a client secret of that app registration |
| `ENTRA_ADMIN_GROUP_ID` | the Object ID of the Entra security group whose members are admins |
| `OIDC_SESSION_SECRET` | at least 32 random characters; encrypts the session cookie and must be identical on every instance |
| `QUARKUS_DATASOURCE_JDBC_URL`, `QUARKUS_DATASOURCE_USERNAME`, `QUARKUS_DATASOURCE_PASSWORD` | the PostgreSQL database; Flyway migrates it on start |

CI (`.github/workflows/treasure-app.yml`) also builds a container image from
`src/main/docker/Dockerfile.jvm` and pushes it to `ghcr.io/<owner>/treasure-app`
(tag `latest`) on every push to `main` or `deploy`; pull requests are built and tested
but publish nothing. The container takes the same environment variables. It runs in the
time zone `Europe/Berlin`, because pickup times and the change history are stored as
local time; set `TZ` to run a stand in another zone. Under the `prod` profile the management
interface is enabled, so health checks are served at `http://<host>:9000/q/health`,
not on port 8080.

In the Entra app registration:

- add a **Web** redirect URI of `https://<host>/callback`
- set the front-channel logout URL to `https://<host>/`
- under **Token configuration**, add a **groups claim**: *Security groups*, and for the
  ID token *Group ID*. The token then lists the object ids of the person's groups
- put the admins into one security group and give its **Object ID** to the stand as
  `ENTRA_ADMIN_GROUP_ID`. Members of that group get the admin badge in the account
  panel after their next sign-in. Only an admin can change devices, assignments and
  other members or create API keys; everyone else who can sign in reads everything
  and edits their own profile. No App Roles are needed.

**First sign-in checklist.** The Entra settings were written from the Quarkus
documentation, not from a live tenant, so verify once with a real account:

1. The login completes and lands on the page that was requested, not on `/callback`.
2. The account panel (top right) shows the `admin` badge for a member of the
   admin group. If it is missing, check that the ID token has a `groups` claim (Token
   configuration), that `ENTRA_ADMIN_GROUP_ID` is the group's Object ID, and that the
   person signed out and in again. Someone in more than 200 groups gets no `groups`
   claim from Entra; limit the claim to groups assigned to the application then.
3. The Members page lists the person after that first login, with name and email
   filled from the token.
4. Sign out returns to `/` and signing in again works without a second consent screen.

Dev mode is unaffected: it keeps using the Keycloak dev container and the demo users
listed above.

---

## Troubleshooting 🔧

**`Failed to start quarkus`** — usually port 8080 is still held by an older run:

```shell
# Linux
sudo ss -ltnp | grep ':8080'
# macOS
lsof -nP -iTCP:8080 -sTCP:LISTEN
kill <pid>
```

Repeat until the lookup returns nothing, then start again.

**Dev Services misbehaving** — check that the Docker daemon is up and no stale Keycloak
/ PostgreSQL containers are left over (`docker ps`, then `docker rm -f <id>`).

---

## Requirements 📋

<details>
<summary>Original project scope</summary>

**Functional**

- Users can see a list of all devices and their current status
- Users can add a new device by filling out a simple form
- Users can edit device details like name and pickup time
- Users can delete a device that is no longer needed
- When a device is assigned to someone it automatically becomes unavailable, when returned it becomes available again
- Users can see who has a device and when they are picking it up

**Non-Functional**

- The app is built with Java and runs as a web application
- All data is saved to a database so nothing is lost on restart
- The interface should be clean and easy to use
- The app should be easy to set up and run locally

**User Stories**

- As a user, I want to see a list of all devices so that I know what is available and what is not
- As a user, I want to add a new device so that it can be tracked in the system
- As a user, I want to edit a device so that I can update its information if something changes
- As a user, I want to delete a device so that the list stays clean and up to date
- As a user, I want to see who has booked a device so that I know who is responsible for it
- As a user, I want the device status to update automatically so that I don't have to do it manually
- As a user, I want to see the pickup time of a device so that I know when it will be returned

</details>
