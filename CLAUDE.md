# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with
code in this repository.

## What this project is

Treasure is a device-management web app for organizations (tenants): a
hardware inventory, assignment of devices to members, and a change history of
who changed what and when. `README.md` is the authoritative overview and
`CONTRIBUTING.md` holds the house rules.

The repository contains **one** Maven project, `app.treasure.treasure-app/`,
plus the shared formatter config in `formatter/` and CI in `.github/`. There
are no other modules or microservices.

## Build Commands

All Maven commands run from `app.treasure.treasure-app/`:

```bash
./mvnw quarkus:dev              # dev mode with live reload, http://localhost:8080
./mvnw test                     # run tests
./mvnw test -Dtest=ClassName    # run a single test class
./mvnw verify                   # tests + JaCoCo report (what CI runs)
./mvnw package                  # builds target/quarkus-app/quarkus-run.jar
./mvnw formatter:validate       # check formatting
./mvnw formatter:format         # apply formatting
```

Quarkus Dev Services start PostgreSQL and Keycloak in Docker automatically in
dev and test mode. There is no compose file; Docker must be running.

`formatter:validate` is bound to the `validate` phase, so every build
(including the IDE's background import) fails on unformatted code. Run
`./mvnw formatter:format` before committing.

Opening the folder in VS Code triggers a background import and compile by the
Java language server. That fills `target/` but does not start the app.

## Architecture

**Stack:**

- **Quarkus 3.40.1.1**, Java 25
- **Renarde 3.1.10** - server-side web framework on Qute + RESTEasy Reactive
- **Hibernate ORM Panache** with the repository pattern
- **PostgreSQL**, schema owned by **Flyway** (`src/main/resources/db/migration`,
  Hibernate only validates). Never edit an applied migration; add a new
  versioned file.
- **OIDC** authorization-code flow (`application-type=web-app`): Keycloak Dev
  Services in dev and test, Microsoft Entra ID under the `prod` profile (see
  the `%prod.quarkus.oidc.*` block and the README's deployment section). The
  admin role comes from the token: a Keycloak realm role in dev; on a stand the
  ID token's `groups` claim (`roles.role-claim-path=groups`) and
  `AdminGroupAugmentor`, which grants `Roles.ADMIN` to members of the Entra
  group `ENTRA_ADMIN_GROUP_ID` and drops the group ids. The session cookie key comes from
  `OIDC_SESSION_SECRET` on the stand and a fixed dev-only value in dev and test
- **htmx 2.0.11** for row-level partial page updates; a failed htmx request
  shows a "Not saved" notice (`initRequestErrors` in `devices.js`)
- **Quarkus MCP Server** (`quarkus-mcp-server-http`) at `/mcp`: the tools in
  `TreasureTools`, authenticated by personal API keys
  (`McpTokenAuthenticationMechanism`, selected for `/mcp` in
  `application.properties`) instead of the OIDC login
- **SmallRye Health** at `/q/health`

**Package layout** (feature-based, under `src/main/java/app/treasure/`):

```
dashboard/api        DashboardResource: "/" overview (counts, devices per group, longest held, recent activity)
device/
  api                DeviceResource: all /devices routes (list, create, edit, assign, bulk actions)
  domain             Device, DeviceHistory (every field change is recorded)
  filter             DeviceSearch (the filter values of the device list)
  repository         DeviceRepository (search builds the filtered, paged query), DeviceHistoryRepository
  service            DeviceService (create/update with validation and history), DeviceAssignmentService
                     (assign/unassign with history); the web controller and the MCP tools both call these
mcp/
  api                TokenResource: /tokens, an admin's personal API keys (shown once, stored hashed)
  domain/repository  McpToken, McpTokenRepository
  security           McpTokenAuthenticationMechanism + McpTokenIdentityProvider: "Bearer trs_..." on /mcp only
  service            McpTokenService (issue with an optional expiry, authenticate, revoke)
  tools              TreasureTools: the MCP tools (list/get/create/update/assign devices, members, overview)
member/
  api                MemberResource: /members, everyone who can hold a device and what they hold; admins add members
                     at /members/new, /members/{id}/edit changes a member, /members/me opens your own
  domain             Member (userName = OIDC principal name; subject = provider user id)
  repository         MemberRepository
  service            KeycloakAdminService (dev bootstrap only), MemberProvisioningService (first-login Member creation),
                     MemberService (add a member before their first sign-in, change one, deactivate/reactivate,
                     mayEdit rule)
shared/
  bootstrap          StartupOrchestrator -> BootstrapService (users, members) -> DataSeeder; only when treasure.bootstrap.enabled;
                     BootstrapConfig maps treasure.bootstrap.* (the demo users are a Map keyed by the segment after users.)
  domain/repository  Tag, TagRepository (the device-group registry)
  api                LanguageResource: POST /language, the language switch of the account panel
  security           Roles, AdminGroupAugmentor (Entra admin group -> admin role),
                     FirstLoginFilter (creates the Member for an unknown OIDC principal and records each sign-in on it),
                     SecurityHeadersFilter (Content-Security-Policy on every rendered page)
  template           UserContext (available in templates as inject:userContext)
  util               FlashKeys, Pager (page number, counts and prev/next links of a paged list),
                     Messages (English text of a message key), LocalPath (redirects stay on this site)
```

**Device status is derived, not stored.** A device is available exactly when
`assignedTo` is null; `Device.getStatus()` and `isAvailable()` compute it and
the `status` column was dropped in `V1.0.7`. Filter on `assignedTo`, never on a
status string.

**Pickup time (Ausgabezeit)** is set to now on assignment and cleared on
unassignment. An admin can correct it while the device is assigned: the edit
form shows a `pickupTime` field only then, and the MCP tools `assign_device`
and `update_device` take a `pickupTime` argument (`yyyy-MM-ddTHH:mm`). All of
them go through `DeviceAssignmentService` (`assign` with a time,
`changePickupTime`), which refuses a time in the future and records an
`UPDATED pickupTime` history entry.

**Paged lists:** the device list and the Members page show `Pager.PAGE_SIZE`
(25) rows per page. Filtering happens in the database
(`DeviceRepository.search(DeviceSearch)`), never by loading every device.
Controllers count the query, build a `Pager` from the `page` query parameter
and pass it to the template, which renders `{#pager pager=pager /}`. The
dashboard and the MCP overview use count queries (`countAssigned`,
`countPerGroup`).

**Members are deactivated, never deleted** (`Member.active`, `V1.0.8`), because
the device history refers to them. A deactivated member stays on the Members
page (listed last), is missing from every assign menu, is refused by
`DeviceAssignmentService.assign`, and their API keys stop working. A member who
still holds devices cannot be deactivated, and nobody can deactivate
themselves.

**Device groups:** `Device.group` is a plain string. Every group that is
saved through the form is also registered in the `Tag` table
(`DeviceService.rememberGroup`), and the form offers the union of those tags
and the groups still present on devices (`DeviceRepository.findDistinctGroups`).
That is why a group survives after the last device leaves it. There is no UI
to delete a group yet. `DeviceService` trims every text field and stores blank
text as null, so the web form and the MCP tools write the same values.

**No organizations (decided 2026-10-15).** The original use cases never
mention tenants, so the organization model inherited from the earlier
accounting app was removed entirely: entity, columns, context class, bootstrap
clubs and tests. Migration `V1.0.2__remove_organizations.sql` dropped the
table and columns. Everyone sees every device and every member.

**Page composition:** the Members page assigns and unassigns through the
existing bulk endpoints `/devices/assign-many` and `/devices/unassign-many`
with a `redirectUrl` of `/members`; `DeviceResource.safeRedirect` accepts any
local path. Overview and Members pass small records (`GroupCount`,
`MemberRow`) to their templates; Qute reads record components like
properties.

**Dev users** (provisioned by the Keycloak dev service and `BootstrapService`):
`admin` and `maria` (both admins) and `thomas` (no role, reads only), all with
password `password`. `DataSeeder` adds four demo members in dev mode.
`treasure.bootstrap.enabled` is true only under `%dev` and `%test`; on a stand
nothing is bootstrapped and `FirstLoginFilter` creates each person's Member
from the ID token (`preferred_username`, `email`, `given_name`,
`family_name`, `oid`), unless an admin already added them on the Members
page: then the login is linked to that row by email. A member without
`joinedAt` shows as "Never signed in", everyone else as "In the system".
Only an admin (`Roles.ADMIN`, the role value `admin`) may change data
(`@RolesAllowed` on every POST and MCP write tool,
`inject:userContext.canEdit` in templates); everyone else who is signed in only
reads, except their own name, email and phone (`MemberService.mayEdit`, also used by
the MCP tool `update_member`). API keys (`/tokens`) and the MCP endpoint are
admin-only, and a key is measured against its owner as they are now, not as
they were when it was created: `McpTokenService.authenticate` refuses a key
that has expired (`McpToken.expiresAt`, optional), or whose owner is
deactivated, is no longer an admin (`Member.admin`), or last signed in to the
web app more than `treasure.api-keys.sign-in-max-age` (30 days) ago
(`Member.lastSignInAt`). `FirstLoginFilter` writes both member fields from the
OIDC login, at most once an hour per person. That is what ends the keys of
someone disabled in Entra. Admin is the only role. A `super_admin` role existed until
2026-11-05 and a `user` role until 2026-11-17; neither gated anything (a
signed-in person without a role already had exactly the rights of `user`), so
both were removed.
`@TestSecurity` identities carry no token and are skipped by the filter, so
tests create members themselves.

**Templates:** `src/main/resources/templates/<ControllerName>/<method>.html`.
Layout is `main.html`; reusable tags live in `templates/tags/` (`header`,
`flashNotifications`, `deviceFormFields`).
`create.html` and `edit.html` share the form through
`{#deviceFormFields device=device groups=groups /}`; the create page passes an
empty `new Device()` as the form-backing object.

**Static assets:** `src/main/resources/META-INF/resources/`. The behaviour of
the device pages (search, filter panel, selection, assign menus, dialogs,
flash auto-dismiss) lives in `js/devices.js`, the layout behaviour (side nav,
theme toggle, account panel) in `js/shell.js`, and the three tiny scripts that
must run before the first paint in `js/theme-init.js`, `js/body-theme.js` and
`js/nav-init.js`; `main.html` loads them all. **Templates contain no inline
`<script>` and no `on*` attributes:** the Content-Security-Policy
(`SecurityHeadersFilter`) blocks them, and Qute would parse `{` in them as
expressions anyway. Wire behaviour by id or `data-*` attribute from a static
file.

## Renarde & Qute Conventions

**Controllers:**

- Extend `Controller` from Renarde, annotate the class with `@Authenticated`
  and `@Path`
- Declare templates in a `@CheckedTemplate public static class Templates`
  with `native` methods, one per template
- A native method named `index$row(...)` renders the `{#fragment id=row}`
  block of `index.html`. htmx posts to `/devices/{id}/assign` and
  `/devices/{id}/unassign` and swaps that single table row
- Form fields arrive via `@RestForm` parameters; POST handlers are
  `@Transactional`
- After a POST, redirect with `seeOther("/devices")` and leave a message with
  `flash(FlashKeys.SUCCESS, "...")` or `flash(FlashKeys.ERROR, "...")`.
  `main.html` includes `tags/flashNotifications.html`, which renders the
  `success`, `error`, `warning` and `info` keys as Carbon notifications
- htmx responses (`index$row`) cannot carry a flash; the swapped row is the
  feedback
- Never write `Device` fields or `DeviceHistory` rows in a controller or MCP
  tool: go through `DeviceService` (create, update) and
  `DeviceAssignmentService` (assign, unassign), which record the history

**Qute CheckedTemplate limitations:**

- NO direct Java method calls like `ZoneId.systemDefault()` in templates
- NO safe navigation operator `?.`; use the Elvis operator `?:` instead
- Put presentation helpers on the entity (`getFormattedPickupTime()`,
  `getBookedName()`, `getDaysHeld()`)

```java
// In entity class
public String getFormattedPickupTime()
{
	return pickupTime != null ? pickupTime.format(formatter) : "";
}
```

**Template injections:** `inject:userContext.username`, `.email`, `.roles`,
`.firstLetter`, `.canEdit` and `inject:vertxRequest.path` (used for the
active side-nav entry).

**Logging:**

**IMPORTANT:** Always use SLF4J for logging. Never use `System.out.println()`
or other logging frameworks.

```java
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

private static final Logger LOG = LoggerFactory.getLogger(MyClass.class);
```

Log levels:
- `LOG.error()` - failures and exceptions that need attention
- `LOG.warn()` - issues that might cause problems
- `LOG.info()` - important operations (user actions, service calls, state changes)
- `LOG.debug()` - detailed debugging information

Add reasonable logging for create/update/delete, external calls (Keycloak),
state changes and error conditions.

**Roles and Security:**

**IMPORTANT:** Always use role constants from `Roles.java` instead of
hardcoded strings.

```java
import app.treasure.shared.security.Roles;

if (securityIdentity.hasRole(Roles.ADMIN)) {
    // Admin-only operations
}
```

- `Roles.ADMIN` = "admin" - changes devices, assignments and members,
  creates API keys. The same value must be the Keycloak dev role in
  `application.properties`. On a stand nobody sends this name: members of the
  Entra admin group get it from `AdminGroupAugmentor`.
- There is no other role: a signed-in person without `Roles.ADMIN` reads
  everything and changes only their own profile. In tests that is
  `@TestSecurity(user = "maria")` without `roles`.

**Form handling:**

- Every POST form needs `{#authenticityToken /}` for CSRF protection
- Use `@RestForm` for form parameters

## Testing

**Patterns:**

- `@QuarkusTest` on the class, `@TestSecurity(user = ...)` on methods that hit
  authenticated routes, with `roles = Roles.ADMIN` when the test acts as an
  admin
- Name tests `shouldDoSomething()`
- RESTAssured for HTTP, Hamcrest matchers or JUnit assertions
- Helper methods annotated `@Transactional(TxType.REQUIRES_NEW)` for test data
- Extend `BaseMemberTest` when a test needs members; it provides
  `createTestMember(username)`
- `TestSecurityHelper.TEST_USER_MARIA` holds the default test username
- Clean up what a test created (see the `try/finally` blocks in
  `DeviceResourceTest`)
- Tests tagged `integration` are excluded by Surefire

**Example:**

```java
@QuarkusTest
class DeviceResourceTest
{
	@Inject
	DeviceRepository deviceRepository;

	@Test
	@TestSecurity(user = "maria")
	void shouldOpenDeviceList()
	{
		given()
			.when().get("/devices")
			.then()
			.statusCode(200);
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteDevices(Long... ids)
	{
		for (Long id : ids)
		{
			deviceRepository.deleteById(id);
		}
	}
}
```

**Testing forms with CSRF:** POST endpoints require the CSRF token. Read the
`csrf-token` cookie from a GET and send it back as cookie and form parameter,
see `postBulk` in `DeviceResourceTest`.

## CI

- `.github/workflows/treasure-app.yml` runs `./mvnw -B verify` on every pull
  request and on every push to `main` or `deploy` that touches the app; the
  pushes also publish the Docker image to GHCR as `latest`
- `.github/workflows/claude-code-review.yml` runs an automated review on every
  pull request
- `.github/workflows/claude.yml` runs when `@claude` is mentioned in an issue
  or PR comment
- Dependabot opens daily grouped update PRs for Maven, Docker and Actions

## Frontend

This application uses the [Carbon Design System](https://carbondesignsystem.com/)
with [@carbon/web-components](https://web-components.carbondesignsystem.com/).

**Important:** Use actual Carbon web components, not custom HTML/CSS mimicking
Carbon styles.

### Loading

`main.html` loads the Carbon stylesheet from a vendored copy of
`@carbon/styles` 1.118.0 (`/css/carbon-styles.min.css`) and only the web
components the app renders from the IBM CDN, pinned to 2.66.0:
`https://1.www.s81c.com/common/carbon/web-components/version/v2.66.0/<component>.min.js`
for `ui-shell` (header and side nav) and `notification` (flash messages). Add a
script there before using another `cds-*` element, and bump both the
stylesheet and the pinned version together. htmx 2.0.11 comes from unpkg.
Every CDN script tag carries an `integrity` hash, so a changed version needs a
new hash (the command is in a comment in `main.html`), and a new CDN host must
be added to the policy in `SecurityHeadersFilter`.

App styles live in `treasure-core.css` (brand tokens, UI shell layout, account
panel) and `treasure-pages.css` (everything on the pages: buttons `.btn*`, toolbar,
filter panel, chips, bulk bar, `.device-table`, `.menu`, `dialog.modal`,
`.form-card` and `.field*`). `treasure-pages.css` defines surface tokens
(`--surface`, `--hover`, `--field`, `--success-bg`, ...) once for light and
again under `body.cds--g100` for dark, so new styles should use those tokens
instead of literal colours. The theme toggle switches `cds--g100` on `<html>`
and `<body>`.

The device pages use plain HTML (`<table>`, `<form>`, `<dialog>`) styled with
those tokens rather than Carbon's table and form web components, because the
rows are swapped by htmx and the forms must submit natively.

### Form fields

Every field follows the same markup, see `tags/deviceFormFields.html`:

```html
<div class="field">
  <label class="field-label" for="deviceModel">Model</label>
  <input class="field-input" type="text" id="deviceModel" name="deviceModel"
         placeholder="e.g. A2779" value="{device.deviceModel ?: ''}">
  <span class="field-hint">Optional helper text.</span>
</div>
```

Group fields in a `.form-section` with a `.form-section-title`, lay them out
with `.form-grid` (`.span-2` for full width), and finish the card with a
`.form-actions` bar. Required fields get the `required` attribute; the
`.field-error` text appears through `:user-invalid`, no JavaScript needed.

### Buttons

Native `<button>` and `<a>` elements with the `.btn` classes from
`treasure-pages.css`:

```html
<button type="submit" class="btn btn-primary">Save device</button>
<a href="/devices" class="btn btn-secondary">Cancel</a>
<button type="button" class="btn btn-ghost btn-sm">Clear all</button>
<button type="submit" class="btn btn-danger btn-icon" title="Delete" aria-label="Delete X">...</button>
```

`.btn-primary` is the Treasure orange with dark text and is used once per view
for the main action. Do not use `<cds-button>`; it does not submit forms reliably.

### Dialogs

Use a native `<dialog class="modal">` with `.modal-head`, `.modal-body` and
`.modal-foot`. Open it with a `data-open="dialogId"` button and close it with
`data-close`; `devices.js` wires both. Destructive actions go through the
shared `#confirmDialog` by adding `data-confirm="single"` (plus
`data-device-name`) or `data-confirm="bulk"` to the form.

### Menus

A `.menu-wrap` form with a `data-menu="menuId"` button and a `.menu` child
gives a dropdown. Items with `data-assign="username"` fill the `assignedTo`
field and submit; items with `data-pick-name="ids" data-pick-value="…"` fill
any named field and submit. Both are handled by `devices.js` on every page.

### Notifications

Controllers set flash messages; the layout renders them. If a page needs a
static notice, reuse the same element:

```html
<cds-inline-notification kind="info" title="Note" subtitle="..." low-contrast>
</cds-inline-notification>
```

### Carbon UI Shell (navigation)

`main.html` renders `<cds-header>` and `<cds-side-nav collapse-mode="fixed">`.
Carbon's side nav is `position: fixed` and does NOT offset the page content.
The `.app-container` gets its `margin-left` from a `side-nav-expanded` class
on `<html>` that `theme-init.js` sets before the first paint and a
`MutationObserver` in `shell.js` toggles when the nav's `expanded` attribute
changes. Keep that mechanism when touching the layout.

Use `collapse-mode="fixed"` for the main navigation, not `rail`, which
collapses as soon as the mouse leaves.

### Colours

Use the CSS custom properties from `treasure-core.css` instead of hardcoded
colours:

```css
var(--treasure-primary)        /* #FF8200 - Treasure orange, for fills and borders */
var(--treasure-primary-hover)  /* #E67500 */
var(--treasure-primary-active) /* #CC6800 */
var(--treasure-primary-light)  /* #FFECD9 light, #3D2A14 dark - tinted backgrounds */
var(--treasure-primary-text)   /* #A35300 light, #FFB366 dark - orange as text */
var(--treasure-on-primary)     /* #161616 - text on an orange fill */
```

#FF8200 is too light for white text (about 2.4:1), so primary buttons use dark
text, and orange text on light surfaces uses the darker `--treasure-primary-text`
shade instead of the fill colour.

Carbon status colours: green `#24a148` (success), red `#da1e28` (error),
yellow `#f1c21b` (warning). For Chart.js use the Treasure orange as the
primary series colour.

### Qute syntax in these templates

```html
<!-- Conditional attribute -->
<cds-side-nav-link href="/devices" {#if inject:vertxRequest.path.startsWith('/devices')}active{/if}>

<!-- Null-safe value: Elvis, never ?. -->
<input class="field-input" value="{device.deviceName ?: ''}">

<!-- Loop -->
{#for member in members}
<button type="button" data-assign="{member.userName}">{member.firstName} {member.lastName}</button>
{/for}
```

## Languages (English and German)

Every text a person reads comes from `src/main/resources/messages.properties`
(English, the default locale) and `messages_de.properties` (German), through
Renarde's i18n. **Never write literal UI text in a template, controller or
script**; add a key to both files (`MessagesTest` fails when one is missing).

- **Templates:** `{m:devices.title}`, with arguments `{m:pager.status(pager.page, pager.pageCount)}`.
  `%s` marks an argument. Singular and plural are two keys (`.one`, `.many`)
  chosen with `{#if count == 1}`. Do not end a key in `raw`, `safe` or `or`
  (Qute would read them as its own operators).
- **Controllers:** `flash(FlashKeys.SUCCESS, i18n.formatMessage("device.flash.created", name))`;
  `i18n` is a field of Renarde's `Controller`.
- **Services** throw `DeviceValidationException` / `MemberValidationException`
  with a key and arguments. Controllers translate them with
  `i18n.formatMessage(e.getKey(), e.getArgs())`; `getMessage()` is the English
  text, which the MCP tools and the log use. MCP always answers in English.
- **Scripts:** `devices.js` reads its texts from the `data-*` attributes of
  `#i18n` in `main.html` with `t('key', args)`; add the attribute there.
- **Which language:** the `_renarde_locale` cookie set by `POST /language`
  (`LanguageResource`, the buttons in the account panel), else the browser's
  `Accept-Language`, else English. `quarkus.locales` in
  `application.properties` lists the languages; a new one needs a
  `messages_<lang>.properties`, an entry in `LanguageResource.LANGUAGES` and a
  button in `tags/header.html`.
- **Not translated:** stored values (condition values such as `lightly damaged`,
  history field names, group names), role names, MCP tool texts and log lines.
  The condition is shown through `{#condition value=... /}`.
- Tests send no `Accept-Language`, so they see English; send the header or the
  cookie to test German (`LanguageResourceTest`).

## Common Gotchas

1. **Formatter runs on the validate phase** - run `./mvnw formatter:format`
   before committing
2. **CheckedTemplate expressions** - no Java calls and no `?.` in templates
3. **CSRF tokens** - every POST form needs `{#authenticityToken /}`
4. **.gitignore patterns** - use `/tags` not `tags` to avoid ignoring
   `templates/tags/`
5. **Carbon UI Shell layout** - the side nav does not offset content; see the
   Frontend section
6. **Qute section blocks** - `{#moreStyles}` must close with `{/moreStyles}`,
   not `{/if}`. Mismatched closing tags cause template parser errors
7. **Inline JavaScript in templates** - the Content-Security-Policy blocks
   inline scripts and `on*` attributes, and Qute treats `{name` as an
   expression. Put page scripts in `META-INF/resources/js/` instead
8. **Carbon collapse modes** - use `collapse-mode="fixed"` for the main
   navigation
9. **Port 8080 already in use** - a previous dev-mode run is still alive; see
   the Troubleshooting section of `README.md`

## Git

- Gitmoji with the official emoji as Unicode and a scope:
  `✨ (device): Add assignment filter`, followed by a longer description or
  bullet list if needed
- Branches: `feature/`, `fix/`, `refactor/`, `docs/`
