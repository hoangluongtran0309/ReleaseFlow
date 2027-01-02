# Implementation Status

## Implemented

Slices are grouped in the order their migrations were added. A migration is named once,
where it first appears; ADRs are linked from the slice they record.

### Foundation (V1–V3)

- One Java 21, Spring Boot 4.2.1 Maven application.
- JSON status endpoint and server-rendered home page.
- Organization plus administrator AppUser registration through REST and
  Thymeleaf.
- PostgreSQL persistence and Flyway `V1`, with Hibernate schema validation.
- Flyway `V2` for tenant-scoped Projects and GitHub integrations.
- Canonical unique emails, BCrypt password hashes, and atomic registration.
- Session authentication, tenant-bearing principal, form login, POST logout,
  and CSRF protection shared by REST and UI.
- Authenticated session identity and a public CSRF-token endpoint.
- Problem Details responses with stable codes for implemented API failures. MVC preserves
  the request path in `instance`, including `/error` on an error dispatch.
- Project creation/listing through shared REST and Thymeleaf application
  behavior.
- One canonical GitHub repository per Project, unique inside an Organization (V2;
  since V18 a Project may have several sources).
- Per-integration webhook IDs, one-time 256-bit secret reveal, and AES-256-GCM
  encrypted secret storage with tenant-bound authenticated data.
- PostgreSQL Testcontainers coverage including migration, constraints,
  cross-tenant lookup, negative security paths, REST, and UI.
- Workspace UI built with Tailwind CSS 4, DaisyUI 5, the Thymeleaf Layout
  Dialect, and Alpine.js, with a light/dark theme and a Maven-managed Node.js
  toolchain; the ReleaseFlow wordmark follows the resolved theme while the compact
  mark remains available for favicons and public changelog headers.
- Signed GitHub webhook intake: a sessionless endpoint per integration,
  constant-time HMAC-SHA256 verification before payload parsing, tenant
  identity from the verified integration, and repository identity checks.
- Flyway `V3` for normalized merged-pull-request changes, idempotent per
  Project and pull request number, and the last accepted delivery time.
- `ping` acknowledgement, ignored unrelated events, and a Projects page setup
  step showing the last verified delivery.

### Classification and review (V4–V6, V11)

- Deterministic classification of each recorded change from its title type,
  labels, and `BREAKING CHANGE` footer, with explainable reasons.
- Mandatory review for breaking and Unknown changes, also enforced by a
  database constraint; Flyway `V4` marks earlier changes Unknown.
- A per-Project Change Inbox through Thymeleaf and REST with category and
  review-status filters.
- Optional automatic AI classification ([ADR-0009](adr/0009-automatic-ai-classification.md)) with OpenAI, Anthropic, or
  DeepSeek behind one `AiChangeClassifier` interface: one request per change in
  the worker, a shared JSON contract with a neutral summary, rules and review
  triggers that always win, explicit FAILED states with a fallback trigger, no
  automatic retry, stale-claim completion without a second call, a manual retry
  for failures and older Unknown changes, and Flyway `V5` and `V11`.
- An Organization output language (BCP 47) chosen at registration, changed by
  administrators through Thymeleaf and REST, and used for AI summaries.
- Human review of any change through Thymeleaf and REST: the reviewer confirms
  or corrects the category and breaking flag, and the reviewer and time are
  recorded. Flyway `V6` adds the review columns, a same-tenant reviewer foreign
  key, and constraints so breaking, Unknown, and AI-suggested changes leave
  review only through a recorded review.

### Releases and publication (V7–V8)

- Release management through Thymeleaf and REST: several releases per
  Project, version and summary, an optional planned release time, processed
  changes added by hand or all at once, removal, discard until publication,
  and a grouped release note preview. Flyway `V7` enforces one release per
  change and same-Project, same-tenant membership.
- Immutable Release Note publication of an approved release: at first a snapshot of
  sections and Markdown (kept since V13 as the legacy note of releases published
  before audiences, which freeze their audience notes instead), the publisher and time, a read-only page with
  copyable Markdown, unique versions per Project, and Flyway `V8` triggers that
  reject any change to published releases, their changes, and their notes.

### Roles, supply chain, and processing (V9–V10)

- Administrator and member roles with single-use, hashed, expiring member
  invitations through Thymeleaf and REST, a Members page, and Flyway `V9`.
- A two-stage, digest-pinned, non-root container image whose health check calls
  the private management port, and a Docker Compose demo stack with PostgreSQL,
  Prometheus, and Grafana that requires its secrets to be supplied.
- GitHub Actions gates: Conventional PR titles, actionlint, npm audit, Maven
  verification, CodeQL, dependency review, a full-history Gitleaks scan, and
  a Trivy image scan with a Compose smoke test; weekly Dependabot updates.
- Optional, write-only GitHub access tokens set by administrators through
  Thymeleaf and REST, checked against the repository's pull requests before
  they are stored encrypted, with Flyway `V10`.
- A durable change processing queue: webhook intake records a `PROCESSING`
  change and a job; a scheduled worker claims jobs with `SKIP LOCKED`, lists
  changed files outside any transaction, retries transient provider failures,
  and recovers stale claims.
- Typed review triggers for sensitive paths and unavailable file lists, a
  configurable sensitive-path baseline, a documentation-only rule, and Flyway
  `V10` constraints that keep processing changes unsettled and triggered
  changes in review until a person reviews them.

### Release review lifecycle (V12)

- A release review lifecycle ([ADR-0010](adr/0010-release-review-lifecycle.md)): request review, `APPROVE` or `EDIT`
  decisions on each change that also review the change, rejection that removes
  a change, approval with the approver recorded, return to draft, status
  filters, a progress stepper, and a release-assignment endpoint. Flyway `V12`
  adds the statuses, schedule and approval columns, `release_change_reviews`,
  and triggers that fix changes and decisions after approval.
- Excluding a change from releases ([ADR-0033](adr/0033-change-exclusion.md)), with
  Flyway `V29`: an administrator records why a change will never ship, no release offers
  it until it is included again, and a trigger keeps it out of `release_changes`.

### Audiences, catalog, signals, and languages (V13–V17)

- Audiences and a release note per audience ([ADR-0011](adr/0011-audience-release-notes.md)), with Flyway `V13`:
  - administrator-managed audiences with fixed codes, communication intents,
    and validated Mustache templates, through Thymeleaf and REST;
  - three presets seeded at registration and by `V13`, in English or
    Vietnamese, which can be reset;
  - one to twenty audiences per Organization, and audiences that notes use
    cannot be deleted;
  - a narrative per audience in the single AI request, with a response schema
    built for each request;
  - one note per audience written at approval as a digest with English or
    Vietnamese labels;
  - note editing that makes a note manual, and summary and narrative editing
    that records the writer and renders automatic notes again;
  - live previews, Copy and Download, and server-side CommonMark rendering;
  - triggers that allow note writes only while approved and freeze notes on
    publication;
  - a read-only legacy note for releases published before `V13`.
- A category catalog per Organization ([ADR-0012](adr/0012-category-catalog.md)), with Flyway `V14`:
  - administrator-managed categories with fixed codes and six groups, which
    can be archived and restored;
  - the former fixed values seeded at registration and by the migration;
  - rules that resolve a group's preferred category;
  - AI that chooses among active codes;
  - AI proposals of new categories held for an administrator's decision in the
    Categories page, the Change Inbox, and REST;
  - category snapshots on changes;
  - release notes sectioned by group.
- Context sufficiency and possible duplicates ([ADR-0013](adr/0013-context-sufficiency-and-duplicates.md)), with Flyway `V15`:
  - an AI context score, lowered by fixed caps, with a review trigger below a
    configurable threshold;
  - an Inbox filter for insufficient context;
  - trigram and changed-file similarity against the Project's recent changes,
    with a trigger on the newer change;
  - evidence on both cards;
  - one-time decisions by any member through Thymeleaf and REST.
- Sensitive paths per Project ([ADR-0014](adr/0014-project-sensitive-paths.md)), with Flyway `V16`: administrators add
  glob patterns to the deployment's baseline through Thymeleaf and REST,
  members read them, and the worker and AI retries check changes against the
  baseline plus the Project's additions.
- Release notes in several languages ([ADR-0015](adr/0015-multilingual-release-notes.md)), with Flyway `V17`:
  - one to five release note languages per Organization, and one note per
    audience and language at approval;
  - per-language audience templates, made when a language or an audience is
    added;
  - DeepL translation of change summaries and narratives, and of the release's
    own summary (Flyway `V28`), through a durable queue after commit, with a
    per-Organization cache, bounded retries, and a manual retry;
  - notes that are ready, translating, or not translated, a polling release
    page, and publication held until every note is ready, in the service and
    in the database.

### Sources (V18–V21)

- Integration sources and history import ([ADR-0016](adr/0016-integration-sources-and-history-import.md)), with Flyway `V18`:
  - `github_integrations` renamed in place to `integration_sources`, keeping
    webhook paths and ciphertexts, with several GitHub repositories per
    Project and changes identified by source;
  - a project-scoped sources API replacing `/github-integration`;
  - a durable, resumable import of the last 90 days of merged pull requests,
    paged with a cursor, limited to 500 new changes per run, honouring
    `Retry-After`, sharing the webhook intake and processing, and shown in the
    Change Inbox.
- GitLab sources ([ADR-0017](adr/0017-gitlab-sources.md)), with Flyway `V19`:
  - a `source` package holding the provider-neutral vocabulary, and two ports —
    `SourceEnricher` (named `ChangedFileCollector` until ADR-0018) and
    `SourceHistoryReader` — with one implementation per source type; a registry fails
    at startup when a type has no enricher, or when a type that supports history
    import has no history reader;
  - GitLab projects named by their path, including subgroups, on an instance
    from the deployment's allowlist, refused unless it is a plain HTTP or HTTPS
    origin the allowlist names;
  - `POST /webhooks/gitlab/{webhookId}`, proven by Standard Webhooks headers
    within a five-minute skew or by `X-Gitlab-Token`, both in constant time, and
    a 1 MiB limit on any provider's delivery;
  - merged merge requests normalized into the same change, with the merge commit
    falling back to the squash and last commits and the merge time to the last
    update;
  - changed files from the merge request's diffs, ten pages at most, where a
    collapsed, too large, or truncated diff makes the whole list unavailable;
  - a 90-day history import that asks for the merge requests updated after the
    window's start, least recently updated first;
  - an access token confirmed against `GET /api/v4/projects/{key}` before it is
    stored, with GitLab's own error codes.
- Linear sources ([ADR-0018](adr/0018-linear-sources.md)), with Flyway `V20`:
  - a Linear team connected with the signing secret Linear minted and an API key,
    both write-only, confirmed with GraphQL `team(id)` before anything is stored,
    which is also how the workspace every delivery is checked against is learned;
  - `POST /webhooks/linear/{webhookId}`, proven by a delivery header, a hex HMAC of
    the raw body, a `webhookTimestamp` (the time Linear sent it) within 60 seconds, and
    the workspace, with the proof that failed named in the log (amended 2026-11-19);
  - only an issue that really moves into a completed state recorded, by its UUID,
    with the number a person sees kept for release notes;
  - `ChangedFileStatus.NOT_SUPPORTED` and a `SENSITIVE_KEYWORD` trigger from the
    seven-word scan of a change's own title and description, so a source without
    files needs review only on a match;
  - the issue read back over GraphQL, so a change carries its current wording;
  - `changes.source_type`, tied to the source by a composite foreign key, which
    keeps a merge commit and a target branch on a code host's change and off an
    issue tracker's;
  - history import refused for a type that has none, in REST and in the UI.
- Jira sources and linked context ([ADR-0019](adr/0019-jira-sources-and-linked-context.md)), with Flyway `V21`, which reaches
  parity milestone M2 — every planned source exists:
  - a Jira Cloud project connected with its `atlassian.net` site, key, account
    email, and API token, confirmed with Jira before anything is stored, and
    with no webhook or secret;
  - polling as `JIRA_POLL` source sync jobs that nobody requests, scheduled from
    each source's `next_poll_at`, reading issues that moved into Done through
    the JQL search with a ten-minute overlap, and keeping the cursor on failure;
  - `SourceSyncWorker` and an opaque `SyncCursor`, so imports and polls share
    one claim, retry, and recovery path;
  - linked context for GitHub and GitLab changes: up to 250 commit messages read
    only to find keys, up to ten Jira issues fetched, six recorded statuses, and
    the `LINKED_CONTEXT_UNAVAILABLE` trigger;
  - linked issues in the AI prompt, the Change Inbox, and audience templates;
  - a Jira card on the Projects page and a poll row in the Change Inbox.

### Automation and the public changelog (V22–V26)

- Automation rules and runs ([ADR-0020](adr/0020-automation-rules-and-runs.md)), with Flyway `V22`:
  - a rule that fires when a release is published or when an administrator runs
    it, scoped to one project or to every project, holding an ordered list of
    actions, each naming the audience and language whose note it delivers;
  - enabling as the promise the deliveries can be made: project and audience
    ownership, a configured release language, one GitHub source for a GitHub
    Release action, a deployment that can carry the action out, and a usable
    configuration and secret;
  - publication that writes one outbox row and nothing else, so no rule can undo
    a release, and a worker that turns it into runs after the commit — once per
    rule and release, and once per manual request ID;
  - durable runs with `PENDING`, `RUNNING`, `SUCCEEDED`, `FAILED`, `UNKNOWN`, and
    `CANCELLED`: the first action that does not succeed stops the rest, an action
    whose worker stopped becomes unknown after five minutes and is never repeated
    without a person confirming the duplicate, a retry resets only that action,
    cancelling lets the action already running record its result, and cancelling a run
    with no action pending or running changes nothing (#187);
  - a delivery whose request provably never left — refused, a host that does not resolve,
    a connect timeout, a failed TLS handshake, or a mail server never connected to — is
    `FAILED` with `destination_unreachable` and retried without confirmation; every call
    connects within half of its timeout, and email is bounded like the rest;
  - every scheduled worker on a scheduling thread of its own, so one held job no longer
    stalls the others;
  - GitHub Release deliveries that borrow the project's source token and mark
    their own release, Slack deliveries to an allowlisted incoming webhook, and
    email deliveries through the deployment's SMTP server;
  - action secrets encrypted and bound to their action, never read back;
  - an administrator-only `/api/automation/**` and `/automation`, with the run
    history as the first paged list in ReleaseFlow.
- Scheduled, reminding, and called-from-outside automation rules ([ADR-0021](adr/0021-scheduled-and-signed-automation-triggers.md)),
  with Flyway `V23`:
  - a six-field cron schedule in an IANA time zone that repeats one published
    release, taking that release's own project, with the next firing always
    booked from the present so downtime owes one catch-up run and not a queue of
    them, and a preview of the next firing before a rule keeps the schedule;
  - a reminder 0 to 365 days before an approved release's planned time, whose
    identity is that moment, so rescheduling a release earns exactly one more
    reminder and scanning the same state again earns none;
  - both restricted to the actions that only tell people something — Slack, email,
    and, since ADR-0025, Microsoft Teams — because nobody is watching when a rule
    ReleaseFlow set off goes off;
  - a trigger worker that only writes runs, claiming a due schedule with
    `FOR UPDATE SKIP LOCKED`, and a rule that is off or archived that can never
    be claimed;
  - a signed `POST /webhooks/automation/{webhookId}`, answering `202` with the
    run and a signed path to read it back: HMAC-SHA256 over the timestamp, the
    delivery, the method, the path, and the body's digest, compared in constant
    time within five minutes of skew, with the Organization taken from the rule
    and a body of at most 64 KiB;
  - a delivery identifier that makes a retried call the same run;
  - a webhook secret bound to its rule and path, shown once when the rule is
    written and once more when it is rotated, which keeps the path and stops the
    old secret at once.
- A public changelog ([ADR-0022](adr/0022-public-changelog.md)), with Flyway `V24`:
  - an Organization address of one DNS label, unique across the deployment, made from
    its name when it registers and moved only by an administrator, who is told that
    links already shared stop working;
  - a `PUBLIC_CHANGELOG` automation action that copies one audience's note, in one
    language, into an immutable public entry with the Organization, project, version,
    and audience as they read then;
  - a repeat that is free and a rewrite that is refused: one entry per release,
    audience, and language, and per action run, so retrying an action succeeds while
    different words for the same publication fail as `public_changelog_conflict`;
  - the only action that reaches no provider, and so the only one that opens a
    transaction of its own; it is refused on scheduled and reminder triggers, which take
    only the actions that tell people something (Slack, email, and, since ADR-0025,
    Microsoft Teams);
  - anonymous pages at `/changelog/{slug}`, a permanent entry with an ETag and a day's
    caching, and an RSS 2.0 feed of the 50 newest entries, all on their own security
    chain that creates no session and permits nothing but GET;
  - notes rendered by the same `MarkdownHtml` the application's own pages use, so raw
    HTML is escaped, link targets sanitized, and images become plain links;
  - absolute links built from `RELEASEFLOW_PUBLIC_BASE_URL`, never from a request, and
    optional `{slug}.{domain}` routing for deployments that provision wildcard DNS.
- Notion and Confluence automation actions ([ADR-0024](adr/0024-notion-and-confluence-actions.md)), with Flyway `V25`:
  - a `NOTION` action that files the note as a child page under a page an
    administrator names, titled `Release <version>`, with an integration token as its
    secret and the API version pinned by `RELEASEFLOW_NOTION_VERSION`; the page id is
    accepted as Notion writes one, with or without dashes;
  - a `CONFLUENCE` action that creates a page in a Cloud space from the note rendered
    by `MarkdownHtml`, authenticated by the account's email and an API token, with an
    `<!-- releaseflow-action:{id} -->` comment recording which run wrote it;
  - a Confluence site that must be exactly one label beneath `atlassian.net` over
    HTTPS, with no credentials, port, path, query, or fragment, checked when the action
    is written and again before every delivery, while Notion's own address stays
    deployment configuration no request can choose;
  - payloads bounded before any network call, 450,000 bytes for Notion and 2,000,000
    for Confluence;
  - a 4xx recorded as `FAILED`, a 5xx or a lost connection as `UNKNOWN`, and a redirect,
    which neither client follows, as `FAILED`; neither is ever retried on its own, and a
    repeat still needs a person to confirm the duplicate;
  - both refused on scheduled and reminder triggers, like every action other than Slack,
    email, and Microsoft Teams.
- Microsoft Teams and Zendesk automation actions ([ADR-0025](adr/0025-teams-and-zendesk-actions.md)), with Flyway `V26`:
  - a `MICROSOFT_TEAMS` action whose secret is the Workflows callback URL itself,
    accepted only as HTTPS on one label beneath `environment.api.powerplatform.com`,
    with the Workflows trigger path and its own `sig` signature, checked when written and
    again before every delivery, and never followed through a redirect because the URL is
    a credential;
  - a plain-text message of `Release <version>` and the note, with 28 KiB measured on the
    written request rather than on the message;
  - a `ZENDESK` action that takes a short-lived client-credentials token and then
    publishes a Help Center article from the same `MarkdownHtml` output, in the action's
    language, with `draft=false`, `notify_subscribers=false`, and a user segment only when
    one is configured;
  - a subdomain that is one DNS label rather than a URL, so the only help centre an action
    can reach is its own, and section and segment ids that are positive numbers;
  - every failure of the token call recorded as `FAILED`, including a 5xx, because nothing
    is published until the second call, while the article call keeps the usual mapping and
    a 2xx naming no article is `UNKNOWN`;
  - Microsoft Teams allowed on scheduled and reminder triggers, which now admit every
    action that only tells people something, while Zendesk is refused with the rest.

### Operations, interface, and distribution (V27 and no-migration slices)

- Deployment observability ([ADR-0026](adr/0026-deployment-observability.md)), with no migration:
  - Actuator on its own port, 8081 on loopback by default, exposing only `health`
    without component details and `prometheus`, behind a security chain matched with
    `EndpointRequest.toAnyEndpoint()` that denies everything else and creates no session;
  - four metrics whose labels all come from finite sets —
    `releaseflow.classification.completed` by `needs_human_review`,
    `releaseflow.classification.collect_to_complete` as a timer with service-level
    objectives from one second to ten minutes,
    `releaseflow.classification.provider.requests` by `provider` and `outcome`, and
    `releaseflow.automation.action.executions` by `trigger` and `outcome`;
  - no Organization, Project, release, rule, run, action, model, external reference, or
    error text anywhere in a label, enforced by building every series from enums at
    startup and asserted by both unit tests;
  - every series registered at zero when the application starts, so a panel reads zero
    rather than "no data" and CI can prove all four families are scraped;
  - a count that follows the write: a classification after its transaction returns, a
    delivery after its outcome is durable and only while this worker held the claim, and
    an abandoned action as `unknown` when recovery marks it so;
  - one decorator counting every provider request exactly once, for all three providers
    and for a person retrying by hand;
  - a Compose stack with Prometheus and Grafana on a network marked `internal: true`, the
    management port never published, seven days of history, and a *ReleaseFlow
    Operations* dashboard of seven panels;
  - a container workflow that proves the management port is private and that all four
    metric families reach Prometheus.
- UI localization ([ADR-0027](adr/0027-ui-localization.md), migration `V27`):
  - an English or Vietnamese interface, chosen per person, from one bundle per language
    holding every page, form message, and error explanation;
  - `UiLanguages`, which reads `RELEASEFLOW_UI_LANGUAGES` once at startup, narrows each
    entry to a primary subtag, and refuses a list that names no usable language;
  - `UiLocaleResolver`, which picks a request's language from a `?lang=` on a GET, then
    the `releaseflow_lang` cookie, then `app_users.ui_locale`, then `Accept-Language`,
    then the first configured language, narrowing each step and reading the account's
    column as it is now, so a choice reaches every session of that person on its next
    request ([ADR-0034](adr/0034-account-language-per-request.md)), with
    `UiLanguageParameterInterceptor` keeping a supported `?lang=` in the cookie, never on
    the account, everywhere except the publicly cached changelog;
  - `GET|PUT /api/me/ui-locale` and a picker in the user menu; a change saves the account
    column and writes the cookie, which outranks it, and null means the browser decides;
  - `LocalizedException`, which every user-facing failure extends, carrying a bundle key
    and the values its sentence fills in, so a new failure that forgets its key does not
    compile;
  - localized `title` and `detail` on every Problem Details response, including the 401
    and 403 the security filter chain writes, with every error `code` unchanged;
  - localized Bean Validation, through a validator wired to a message source over the same
    bundle, and translated `typeMismatch` messages for a value a field cannot hold;
  - a public changelog whose chrome follows the reader while each published note keeps the
    language it was published in, still without a session or an account read;
  - `getLabelKey()` on the seven enums a page names and `messageKey()` on a review trigger,
    with the English label left where recorded evidence keeps it;
  - `app.js` with no wording left in it: components that show a label read it
    from a `data-` attribute the template rendered;
  - tests that hold the bundles to their promises — the two languages carry the same keys
    and fill in the same arguments, every key a template, a constraint, or a controller asks
    for exists, every pattern with a placeholder can be filled in, and no controller hands a
    page a sentence of its own — one that renders every page in Vietnamese and fails on
    any key that reaches the HTML, and template checks that every form taking input has
    `novalidate` and every bound field a place for its error.
- Parity UI and browser tests ([ADR-0028](adr/0028-parity-ui-and-browser-tests.md), no
  migration):
  - a workspace overview that reads the workspace — four figures, each linking to the page
    that can act on them, and the one next step that is unfinished, chosen in a fixed
    order by `NextStep.of(...)` and covered branch by branch by a unit test;
  - `OverviewService`, which owns no data and composes aggregate counts from the change,
    release and project capabilities;
  - Project switchers in the desktop header and mobile navigation, with the last Project
    remembered in an `HttpOnly` cookie that carries no authority: a resource path wins
    over a query, a query wins over the cookie, and every choice is checked against the
    current Organization;
  - error pages for a mistyped address, a page a role does not reach, a form that is out
    of date, and a fault, and a return to sign-in for a form sent after its session ended,
    with
    `UnknownAddressAdvice` answering a browser with a page and everybody else with the
    Problem Details they had, and `PageExceptionAdvice` answering a page that names
    something the Organization does not have with the same 404 page and the failure's
    own words;
  - a toast dismissed by hand rather than on a timer, as WCAG 2.2.1 asks;
  - one shared alert and toast in four severities (success, info, warning, error), each
    with its own colour and icon, that refuse any other severity;
  - `UiNotice`, a severity with a bundle key and its values, which a controller flashes
    across a redirect or puts on the page instead of a sentence, and binding errors that
    carry a failure's own key and values;
  - server-only form validation: `novalidate` on every form that takes input, a drawn
    `*` beside required fields, each error under its field, an error summary above a
    form of several fields, status 400 for a form sent back, automation failures placed
    on the rule field or action row they are about, and a planned release time typed
    only in part reported rather than taken as clearing the schedule;
  - one voice per language, written down with its glossary in `CONTRIBUTING.md`:
    whole English sentences that quote what a person typed, and Vietnamese that asks
    with "Vui lòng …" and keeps product terms in English;
  - tables that become one card per row below 640 px with each cell keeping its heading,
    a keyboard-contained mobile drawer with focus restoration, associated and focused
    field errors, and a 44 px touch-target floor for controls and disclosures;
  - explicit confirmations for automation operations that cancel work or invalidate a
    secret, a genuinely disabled audience-limit action, clipboard fallback announcements,
    and a bounded translation status that never leaves a permanent spinner;
  - Playwright with `@axe-core/playwright` against the demo Compose stack — the release
    pipeline, invitations, and every page in English and Vietnamese, at 360 px light and
    1440 px dark, failing on horizontal overflow, short disclosure targets, or any WCAG
    2 A/AA, 2.1 A/AA or 2.2 AA violation — as a fifth CI job;
  - the accessibility defects that gate found on its first run, all older than it: badge
    contrast in both themes, an `aria-label` on a `<label>`, `role="tablist"` around
    panels a tablist may not contain, and two colours that failed against their surfaces.
- Licence and project metadata ([ADR-0029](adr/0029-one-module-and-the-apache-licence.md), no migration): the Apache
  License 2.0 for the whole repository, copied into the JAR's `META-INF` beside a
  `NOTICE`; POM metadata naming the licence, the author, the project and its source; a
  security policy for reporting a weakness privately; and decision **D1 settled** — one
  Maven module, with the open-core/enterprise split abandoned rather than deferred.
- Release automation ([ADR-0030](adr/0030-release-automation.md), no migration): the
  version comes only from the tag — the POM says `${revision}` (`0.0.0-SNAPSHOT` for any
  other build) and the workflow builds with `-Drevision`. `scripts/release.sh start` and
  `finish` cut a release in two commands: a release branch whose `CHANGELOG.md` entry is
  dated, a pull request into `main`, the tag, and the back-merge; `rc` publishes a release
  candidate and `--hotfix` starts from `main`. A `Release` workflow triggered by a
  `v<version>` tag refuses a tag that is not an ancestor of `main` or has no dated
  `CHANGELOG.md` entry; then runs the whole suite again, checks the JAR's manifest carries
  the version, builds and scans the image, and publishes the JAR, a CycloneDX SBOM of the
  image, `SHA256SUMS`, the licence and the notice, the image on GHCR tagged
  `X.Y.Z`/`X.Y`/`X`/`latest`, a provenance attestation for the image and the JAR, and a
  GitHub release written from the `CHANGELOG.md` entry. CI runs a whole release of the
  scripts against a local remote.
- Quickstart bundle ([ADR-0031](adr/0031-quickstart-bundle.md), no migration): every
  release attaches `compose.yaml`, the released image pinned to
  its digest with PostgreSQL on loopback, and `quickstart.sh`, which checks for Docker,
  writes `.env` with new secrets on the first run and never overwrites it, ignores
  `RELEASEFLOW_*` and `COMPOSE_*` from the shell, refuses a database whose `.env` is gone,
  and waits for the application to be healthy. Both are in `SHA256SUMS` and the provenance
  attestation. CI lints the scripts with a pinned ShellCheck, runs the quickstart under
  bash 3.2, runs the bundle against the image each pull request builds, and checks the
  quickstart and the demo stack forward the same variables.
- Documentation site ([ADR-0032](adr/0032-documentation-site.md), no migration): a
  Docusaurus site in `website/` that reads the guides in `docs/` in place, with a landing
  page, an Introduction and a Getting started guide, browser-side search, both colour
  themes, and English and Vietnamese: the guides, Getting started, Configuration,
  Operations, and the REST API are translated, keeping each English anchor, while the
  architecture, the implementation status, and the decision records fall back to English.
  Screenshots and animations of a sample project illustrate the guides in both languages,
  and the landing, Product, and Self-host pages carry screenshots, captioned recordings of a
  release and of the quickstart, and the Grafana dashboard. Links, anchors, Markdown file links, and images fail
  the build; a link to a file
  beside `docs/` points at it on `main`. A `Docs` workflow builds it on every pull request
  and publishes it to GitHub Pages from `main`, and `scripts/ci/audit-npm.sh website` audits its
  dependencies at high severity, allowing only listed advisories that no release fixes.

### Notes bound to their evidence (V30–V31)

- Notes bound to their evidence, the #15 part of
  [ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md), with Flyway `V30`:
  - a Project context that administrators write on its own page and through
    `GET`/`PUT /api/projects/{projectId}/context`, sent with every AI request for the
    Project's changes and to DeepL as `context`, and part of the translation hash and
    cache;
  - an AI request that says whether the change is merged code or a tracker issue, and
    instructions that forbid consequences, product locations, tracker-issue files, a
    dependency's quoted changelog, and remarks about missing evidence in every field;
  - a migration kind (`required`, `conditional`, `recommended`, `none`, or
    `unspecified` for steps recorded before) and limitations in the neutral summary,
    in Edit summary, translations, and templates, with presets that label a step by
    its kind;
  - a kind that does not match its step corrected rather than rejected, and a step
    without a kind read as `unspecified`, both with a `MIGRATION_KIND_MISMATCH`
    review trigger;
  - approval refused with `409 change_summary_required` while a change with a title
    of fewer than three words has no summary a person wrote, and too little
    description (under ten words, or a context the AI found insufficient) for the AI's;
  - dependency updates, known by a bot author or a `dependabot/` or `renovate/` head
    branch (stored since Flyway `V31`), sent to the AI without their quoted release
    notes, changelog, and commits, and breaking only when their own words say so, a
    rule the prompt carries only for them;
  - AI limitations kept to what the change says it does not do yet, with sentences
    about the input or only about the change's scope dropped by a deterministic filter;
  - an AI migration step that only says nothing needs doing dropped, so its kind is
    `none`;
  - every OpenAI and DeepSeek classification request at the same temperature, `0` unless
    `RELEASEFLOW_AI_TEMPERATURE` names another in the provider's range or `default`, which
    sends none for a model that accepts only its own
    ([ADR-0038](adr/0038-configurable-ai-temperature.md)), and none for the rest of the
    process once a model refuses it, after sending the refused request once more without it
    ([ADR-0039](adr/0039-ai-temperature-fallback.md));
  - Anthropic through anthropic-java 3.x on API version `2026-10-21`, with the key as
    `Authorization: Bearer` and no temperature, the setting still checked at startup and a
    number other than `0` logged as ignored
    ([ADR-0045](adr/0045-anthropic-api-version-2026-10-21.md)).

### A note per audience (V32)

- The per-audience part of
  [ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md) (#16), with Flyway
  `V32`:
  - a narrative per audience of `{relevance, headline, body}`, required for every
    audience code by the response schema and parsed leniently: an unknown relevance is
    `full`, a headline over 20 words or several lines, or one that remarks on missing
    evidence, is dropped, so is each such sentence of a body, and a full narrative with
    no text is left out;
  - `V32` rewriting every narrative stored as a string to a full one without a headline;
  - a note per audience that leaves out a change that is `none` for it unless the change
    is breaking (`none` then reads as `brief`), counts and warns about what it shows, and
    says so when nothing concerns its audience;
  - template variables `headline` (falling back to `whatChanged`) and `relevance`, the
    `brief` section, and presets that lead with the headline, keep detail lines inside
    `{{^brief}}`, and always print a required step (every step since `V48`, below);
  - headlines translated as `headline.<code>` beside `narrative.<code>`;
  - Edit summary, page and API, with a relevance, a headline, and a body per audience,
    still accepting a plain string;
  - preset intents that say when a change is `none` for their audience, an operator
    intent that names something to watch only when the evidence does, and a `support`
    preset that registration seeds, which an Organization registered before it adds by
    creating an audience coded `support` and resetting it to the preset.

### Translation glossary (V33)

- [ADR-0036](adr/0036-translation-glossary.md) (#14), with Flyway `V33`:
  - an Organization glossary of kept terms and fixed translations per language pair, on
    a Glossary page that members read and administrators edit, and through
    `/api/glossary`, with `glossary_term_taken`, `glossary_limit`, and
    `glossary_term_not_found`; at most 500 entries of 1 to 100 characters, uniqueness
    exact, and suggested terms that are only offered;
  - one DeepL v3 glossary per Organization with a dictionary per language pair, synced
    by `GlossarySyncWorker` when an approval needs it, with bounded retries and `456`
    final, so a DeepL API Free account serves one Organization's glossary;
  - the pair's glossary version in the translation input hash and the cache key, so an
    edit translates again at the next approval and an unchanged glossary sends nothing
    twice, the release summary included;
  - an untranslated guard for Vietnamese and non-Latin targets, which translates a
    failing answer again without the glossary, or fails it;
  - the glossary's outcome on each note and per language on the release page and `GET`,
    never blocking approval or publication;
  - [ADR-0040](adr/0040-translation-placeholders.md): placeholders and lowercase
    hyphenated identifiers keep their source's letter case in every recorded translation,
    fresh or cached, without changing any request;
  - code spans DeepL translated get their source text back, paired in order when the
    counts agree and logged by counts when they do not (#107, amending ADR-0040);
  - dotted names, such as `cli.properties`, keep their source's letter case, restored before
    spans are compared, and a span DeepL adds around a name stays (#240, amending ADR-0040);
  - a finished translation is restored whenever it is read, so one recorded by an earlier version
    is corrected when its texts are approved again (#240, amending ADR-0040).

### Security changes and note structure (V34)

- [ADR-0037](adr/0037-security-changes-and-release-note-structure.md) (#17), with Flyway
  `V34`:
  - a security flag beside breaking, set by security labels and CVE identifiers, proposed
    by the AI through one new `security_change` answer, never cleared by it, and always
    reviewed; both review paths and their APIs confirm or correct it, and an older caller
    that leaves it out confirms it;
  - a 🔒 Security section after Breaking, in English and Vietnamese, counted once; a
    breaking security change appears once, in Breaking, marked; operator, contributor,
    and support notes always include a security change;
  - an optional upgrade guide and a previous release on each release, defaulting to the
    Project's most recently published one, with `invalid_upgrade_guide_url` and
    `invalid_previous_release`; the breaking warning links the guide;
  - a footer template per audience and language, with `version`, `previousVersion`,
    `compareUrl`, `upgradeGuideUrl`, and `releaseUrl`, built offline from the Project's
    one GitHub or GitLab source; the operator and contributor presets show the compare
    and upgrade-guide links, and existing ones received them;
  - the upgrade note for custom audience templates in the release-note guide.

### Linked context and folding (V35–V36)

- [ADR-0041](adr/0041-linked-context-and-folding.md) (#19), with Flyway `V35` and `V36`:
  - issue keys in a change's head branch, followed by `-`, `/`, or `_`; in a description
    or commit, a tracker's own key followed by `-` and a lowercase word; the strict rule
    kept in titles and target branches;
  - Linear identifiers linked from GitHub and GitLab changes like Jira keys, over
    GraphQL, with each team's key read once and kept in `external_team_key`; a key that
    cannot be read adds `LINKED_CONTEXT_UNAVAILABLE`;
  - each linked issue's tracker and status category;
  - a read of every linked issue of a release when its review is requested, by
    `LinkedIssueReadWorker` from `linked_issue_reads` with five bounded attempts; notes
    get `status`, `recordedStatus`, and `statusAtReview`, empty for an open status unless
    a person accepted it with **Show this status**, a warning that never blocks;
  - folding suggestions on the Review tab from a linked key or a confirmed duplicate,
    accepted by rejecting the tracker change from the release or excluding it with a
    reason (administrators), or dismissed, each recorded once in
    `release_fold_decisions`; an accepted fold carries the tracker change's breaking and
    security flags into the code change as a recorded review that names the folded change,
    and reads the issue it added as of review.

### Source lifecycle and health (V37)

- [ADR-0042](adr/0042-source-lifecycle-and-health.md) (#21), with Flyway `V37`:
  - disconnecting a source from its page, after a confirmation that says what happens and
    names the enabled rules whose GitHub Release action it leaves without a token, or via
    `POST .../disconnect`: its row and every change it recorded stay; its webhook identity,
    secret, token, and schedule are destroyed in one transaction; its path answers like an
    unknown one; a queued import or poll ends as `source_disconnected`, a running one at
    its next page; nothing else borrows it;
  - reconnecting under the same ID, with a new webhook path and secret (or, for Jira, a
    cursor no earlier than 90 days back), so a later import adds no duplicates;
    connecting a key the Project holds disconnected answers `409 source_reconnect_required`,
    and another Project may connect it once it is disconnected;
  - rotating a webhook secret with the path kept and the old secret stopped at once:
    generated for GitHub and GitLab, pasted for Linear and for a signing token GitLab
    generated, with each provider's steps on the page; a Jira token may change account;
  - a GitHub Release action that fails as `github_source_disconnected`, and succeeds on
    retry after the reconnect, and an Automation page mark on rules with nothing to borrow;
  - source health in the Change Inbox's Source sync panel (now every source), on the
    overview, on the Projects page, and on the source's page: last delivery, deliveries
    refused for their signature since the secret was set, counted exactly with about one
    write per source per second, a quiet flag against each source's own rhythm, and an
    overdue flag for Jira.

### Member roles and removal (V38)

- [ADR-0043](adr/0043-member-roles-and-removal.md) (#20), with Flyway `V38`:
  - administrators change a member's role and remove a member on the Members page or
    through `PUT /api/members/{id}/role` and `DELETE /api/members/{id}`; the last
    administrator is refused with `409 member_last_administrator`, serialised by a lock on
    the Organization row and backed by a deferred constraint trigger;
  - a removed member's row stays, with its name and email, and no password; their address is
    free again, and a person invited back is a new member while their old records stay with
    the removed one;
  - the pending invitations of a removed member, or of a demoted administrator, are revoked;
  - every session of a changed member is refused on its next request by
    `MembershipSessionFilter`, through a `session_version` copied at sign-in;
  - who changed a role or removed a member, and when, in `membership_changes`, shown on the
    Members page and by `GET /api/members/changes`.

### Retiring an audience (V39)

- [ADR-0044](adr/0044-retire-an-audience.md) (#72), with Flyway `V39`:
  - administrators retire an audience and bring it back on the Audiences page or through
    `POST /api/audiences/{id}/retire` and `/restore`, even while notes, rules, or runs
    name it; who did it and when is recorded in `audience_status_changes` and shown;
  - a retired audience gets no AI narrative, no note, no preview, and no translation from
    the next approval, and keeps its templates, narratives, and published notes; with
    nothing retired, notes and translation requests are unchanged;
  - the last active audience is refused with `409 audience_last_active`, serialised by a
    lock on the Organization's audience rows and backed by a deferred constraint trigger,
    and deleting the last active one with `409 audience_last`;
  - the summary edit keeps a retired audience's narrative instead of erasing it;
  - an approved release and its detail API list the publication actions that would skip
    or fail their note check, by rule, action ID, audience, language, and reason, and list
    every later action of a rule whose action would fail as `NOT_REACHED`. Run actions
    expose the same rule action ID for comparison;
  - an automation action for a retired audience is `SKIPPED` with `audience_retired` and
    the run goes on; enabling such a rule is refused with
    `409 automation_audience_retired`, and the Automation page marks it;
  - an automation action whose note has nothing for its audience is `SKIPPED` with
    `nothing_for_audience`, decided when it runs from the release's changes by the rule
    the digest uses, after the retired-audience and missing-note checks; a note a person
    edited is delivered as written, every trigger skips the same way, the run page shows
    the reason in both interface languages, and no migration was needed (#108, amending
    ADR-0035 and ADR-0044);
  - a brought-back audience's note includes every change, under its neutral headline when
    it has no narrative; the Review tab lists those changes, and a person asks the AI for
    only the missing narratives, with the request's rough token size shown first.

### Accepted statuses on the Review tab

- #73, under [ADR-0041](adr/0041-linked-context-and-folding.md), with no migration:
  - the Review tab lists each linked issue whose open status a person accepted, with its
    key, the status the notes print, who accepted it under their name then, and when, while
    the release is in review or approved, in both interface languages;
  - the release API already carried the same on each linked issue;
  - the browser suite reaches it through `tests/e2e/provider-stand-in.mjs`, a Jira and
    GitHub stand-in that only the suite runs.

### Correcting a published note, Slice A (V40–V41)

- #87, Slice A of [ADR-0046](adr/0046-correcting-a-published-note.md), in five pull
  requests. The first, with Flyway `V40`:
  - `release_note_revisions` and `public_changelog_entry_revisions`, only ever inserted,
    each number the next, and the revision an automation action run carried; `CORRECTION`
    is allowed as a run trigger and never as a rule's;
  - a published note reads as its latest revision in the notes API, the release view, the
    download, and what a new automation run carries, and a note's `revision` says which;
  - `GET …/notes/{noteId}/revisions` and `…/revisions/{revision}`, revision 1 being the
    note as published, and `noteRevision` on each action of a run;
  - with no correction, every note, every API field that existed, and every DeepL request
    are as they were.
- The second, with no migration:
  - an administrator corrects a published note by hand, on the release page's
    **Correct this note** or through `POST …/notes/{noteId}/revisions`, saving only text
    whose difference was shown; a stale revision is `409 release_note_revision_stale`,
    unchanged text `409 release_note_correction_unchanged`, and a member `403`;
  - a retired audience's note is corrected the same way, a removed member's revision keeps
    their name, and saving delivers nothing;
  - the published release lists each note's revisions with their differences, Markdown, and
    downloads (`?revision=n`, `400 release_note_revision_invalid` for anything but a positive
    whole number), and each destination with the revision it last received, marked when
    it is behind;
- The third, with no migration, under ADR-0046's amendment of 2026-11-20:
  - rendering a published note again, on the correction page's **Render again** or through
    `GET …/correction-preview?origin=RENDERED`, and saving it as a `RENDERED` revision with the
    preview's hash; a note a person wrote is `409 release_note_manual`, a retired audience
    `409 audience_retired`, a preview that no longer renders `409 release_note_preview_changed`,
    and untranslated texts `409 release_note_render_incomplete`;
  - each translated text read from the cache under the job the release was published with,
    and repaired as ADR-0040 repairs it, with no provider call;
  - a note whose latest revision a person wrote is delivered as written, and a rendered one
    is skipped or delivered by the changes it was rendered from;
  - `GoldenRevisionsIntegrationTest` renders dbvault v1.2.0's six Vietnamese notes again
    against the workspace's second package.
- The fourth, with no migration and no new error code:
  - a corrected public entry shows its latest revision under a correction line in the
    entry's language, with links to earlier revisions, each at
    `…/releases/{entryId}/revisions/{n}`, cached for a day and never indexed; any other
    number is an uncached `404`;
  - an entry is cached for five minutes, with an ETag of its revision and the reader's
    interface language, which also ends a `304` for a page in the language the reader
    left;
  - the feed adds an item per correction, with a `guid` that is no permalink, and closes
    each item, which it never did; an entry nobody corrected is otherwise served byte for
    byte as before, as `PublicChangelogAsTodayIntegrationTest` proves against pages
    captured from the code before it;
  - only a correction run appends a revision.
- The fifth, with Flyway `V41`, under ADR-0046's amendment of 2026-11-21 for the correction run:
  - an administrator delivers a corrected note with **Deliver a correction**, or
    `POST /api/automation/rules/{ruleId}/corrections`, after reading what
    `GET …/corrections?releaseId=` offers: each of the rule's actions, offered when its last
    delivery carried an older revision, or named with the first reason it is not, from a
    retired audience and Zendesk to a destination that already holds the latest;
  - the run's reason, kept in `automation_runs.reason`, is the line a corrected public entry
    shows, one language per run (`400 automation_correction_languages_mixed`); each action
    names the delivery it replaces in `corrects_action_run_id`;
  - a correction is never skipped for having nothing to say, and a retired audience's still
    is; the public changelog appends one revision, treats the same revision twice as the one
    already there, and refuses older text, and any other run meets a corrected entry's latest
    revision;
  - a rule can never have the trigger (`400 automation_trigger_invalid`), and `correction` is a
    metric trigger label from startup;
  - every transaction that creates a run for a release takes the release's lock first;
  - the run history shows a correction with its reason and the revision each action replaces,
    and a destination the release page marks **Behind** links to the form;
  - `GoldenCorrectionRunIntegrationTest` rehearses the 1.4.0 acceptance against the workspace's
    third package: `end_user`/vi rendered again as revision 2, revision 3 by hand, and a
    correction run whose public revision is revision 3's text byte for byte, with the run's
    reason.

### Editing an approved release (V42)

- #114's first part, under [ADR-0047](adr/0047-editing-an-approved-release.md) and its
  amendment of 2026-11-23:
  - a release in review or approved changes its summary and upgrade guide through the
    release's edit, without returning to draft; the version and the previous release stay
    draft-only (`409 release_status_conflict`), and a published release is
    `409 release_published`;
  - once approved, the notes that follow their template are written again, the release records
    who changed each field after approval and when (`summaryChange`, `upgradeGuideChange`), and
    the page lists the notes a person edited before that change, by `last_edited_at`;
  - only the new summary is translated; an edit that would translate more, after the Project
    context or a glossary changed, is held until the count is echoed
    (`409 release_edit_retranslates`, `retranslationCharacters`). This count and the correction
    preview count a shared source text once for its language pair, context, and glossary version;
  - a note's `updated_at` moves only when its ready text changes, by `ready_content_sha256`;
  - `V42` fills `last_edited_at` and the digest for approved releases' notes only, since a
    published release's notes cannot be written.
- The review history of a change, #114's other part, is #143; see [Review history (V45)](#review-history-v45).

### Folds after the release, and without evidence (V43)

- [ADR-0041, amended 2026-11-30](adr/0041-linked-context-and-folding.md#amendment-2026-11-30-after-the-release-and-without-evidence)
  (#110, #74), with Flyway `V43`:
  - a fold that rejects takes a reason, as one that excludes does: `400
    invalid_fold_decision` without one, and a `NOT VALID` check from `V43` on, so the
    rejects recorded before keep none and say "no reason recorded"; the suggestion says
    what each removal leaves, and an administrator's first button excludes;
  - a tracker change whose work shipped with a published code change, by a stored key
    from its own tracker or a confirmed duplicate, is marked in **Available changes** and
    in the release's own list, with **Exclude: already shipped** for administrators; the
    changes API returns it as `shippedWith`;
  - **Add all available** leaves such a change out unless a code change of the release, or
    among those added, holds it, and the page names each one left out;
  - an Inbox card names its change's release and each fold that took it out of one, and
    the changes API returns `release` and `folds`;
  - **Fold into…** on a tracker change of a release in review, and `POST …/folds`: a
    reviewer chooses the code change, with every guarantee of an accepted suggestion and
    the evidence `CHOSEN`; a pair dismissed as not the same work is refused; one decision
    per pair, and one acceptance per release and tracker change; both fold paths take the
    release lock first.

### Glossary counts (V44)

- [ADR-0036, amended 2026-11-30](adr/0036-translation-glossary.md#amendment-2026-11-30-how-many-texts-used-the-glossary)
  (#126), with Flyway `V44`:
  - each translation job counts the texts it translated without the glossary it asked for, and
    each note and revision keeps its language's texts and that count beside its glossary
    status; a text is one field a job holds;
  - the release page says "Applied to 16 of 17 texts" for a language where DeepL answered some
    texts in the source language, with the reason, and offers no retry for it; the API returns
    the counts on `glossaries`, notes, and revisions;
  - an approved release whose glossary sync failed offers **Retry translations**, naming first
    the characters it would send, counted as an edit's are, without sending anything;
  - the browser suite's stack sends DeepL to a stand-in with a key DeepL never issued.

### Content-hashed static assets

- #120, with no migration: every `@{…}` link to `/css/`, `/js/`, `/svg/`, or `/webjars/` names
  the MD5 of the file's content, and only that URL answers `max-age=31536000, public,
  immutable`; the plain path, every page, and the API keep `no-store`, and no asset sends
  `Last-Modified`;
  - a stale hash of a real asset, such as one a public revision page cached before an upgrade
    names, gets the current file with `no-store`; a trailing slash answers as the path without
    it; anything else under those paths is `404`;
  - error pages, such as a member's `403` or an expired form, link hashed assets too: the
    filter that rewrites the links runs in the error dispatch as well as the request;
  - the browser suite checks that a second page takes its stylesheet and scripts from the cache.

### Review history (V45)

- [ADR-0048](adr/0048-keeping-every-review-of-a-change.md) (#143), with Flyway `V45`:
  - every review of a change is a `change_reviews` row, written by `ChangeReviewService` in the
    change's transaction after it locks the change: who, when, where from (the Inbox, a
    release's decision with its version, action, and note, or a fold with the folded change),
    the category and flags it recorded, and whether it corrected or confirmed;
  - the database refuses every update and delete of a row, and `changes_review_in_history`
    refuses a commit that changes a change's review without one; a fold locks its two changes
    in ascending ID;
  - `V45` copies each change reviewed before it as `RECORDED_BEFORE_HISTORY`, and the pages say
    earlier reviews were not kept;
  - the Change Inbox and a release's Review tab list every review under **Reviews (n)**; the
    changes API and a release's `GET` give each change `reviews`;
  - a return to draft and a discarded release keep the reviews their decisions recorded.

### Correcting a published note, Slice B: messages and first deliveries

- The first part of #88 and all of #135, under
  [ADR-0046's 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form),
  with no migration:
  - the correction offer asks its reasons in the amendment's order, gives each offered item a
    `kind`, `CORRECTION` or `FIRST_DELIVERY`, and drops `ONLY_SKIPPED`: an action whose runs were
    all skipped is offered a first delivery of the latest revision unless ADR-0035's skip would
    hold again (`NOTHING_FOR_AUDIENCE`), and is never picked by default;
  - a first delivery is an action run of a `CORRECTION` run that names no corrected delivery,
    decided when the run is created and delivered as at publication; one language per run counts
    only the corrections;
  - Slack, Microsoft Teams, and email take a correction as one new message, offered but not
    picked: "Corrected: Release {version}" and the correction line, in the note's language, then
    the note; GitHub's, Confluence's, and Notion's corrections came in the parts below;
  - action runs give `kind` in a correction run, and the run history reads "Correction: revision
    2, replaces revision 1" or "First delivery of revision 1";
  - "Where it went" asks the form's own code: **Deliver the correction** only where the form
    offers it, **Correct it in Zendesk** with the article and the latest revision's download
    beside a Zendesk delivery (FINDINGS #44), and the form's reason anywhere else;
  - the difference between two revisions is as tall as the note, so a later change is never
    below a fixed box's fold (FINDINGS #46);
  - the browser suite's stand-in answers Slack and Microsoft Teams, so a correction and a first
    delivery reach them on the suite's stack.

### Correcting a published note, Slice B: translating again

- The second part of #88, under
  [ADR-0046's 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form),
  part 3, with no migration:
  - `GET …/correction-preview?origin=TRANSLATED` renders a published note with each text it uses
    under today's Project context and glossary, and adds `characters` and `translation` (`NONE`,
    `PENDING`, `FAILED`, or `READY`); with nothing changed since publication it costs nothing and
    creates no job;
  - `POST …/notes/{noteId}/translations` with `{"characters": n}` sends only the missing texts
    through the queue, one job per subject with only this note's texts, retrying a failed one,
    and answers `202`; a count that has grown is `409 release_note_translation_grown`;
  - a finished translation writes nothing to the note; saving the preview records a `TRANSLATED`
    revision, which claims the glossary only as its answers used it and counts its texts, and a
    preview with a missing text is `409 release_note_render_incomplete`;
  - translating again is refused for a note a person wrote, a retired audience, a language the
    Organization no longer writes (`409 release_note_language_not_written`), and without a
    translation provider (`409 release_note_translation_unavailable`); no AI request is made;
  - the correction page offers **Translate again**, says how many texts are missing or waiting,
    and offers **Send to DeepL** or **Retry the translation** with the characters it costs.

### Correcting a published note, Slice B: GitHub Releases (V46)

- The third part of #88, under
  [ADR-0046's 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form),
  parts 1, 2, and 9, with Flyway `V46` and dbvault's confirmation of GitHub's body (part 7):
  - a GitHub Release takes a correction, picked by default: `GET …/releases/tags/{tag}`, which
    now reads the release's `id` and `draft`, then `PATCH …/releases/{id}` with the body alone,
    the escaped correction line, the note, and the first delivery's marker;
  - `V46` adds `automation_action_runs.sent_body_sha256`, the SHA-256 of every body a GitHub
    Release action run sends, with `\n` line endings, recorded with its outcome whenever the
    write was made, `UNKNOWN` included, and only for that type; no existing row changes;
  - a correction writes only over the body the corrected delivery sent, by its hash, or rebuilt
    as a first delivery's for a delivery from before `V46`; it refuses, with nothing written, no
    release or a draft (`github_release_missing`), a body without the first delivery's marker
    (`github_release_conflict`), and a body a person edited (`github_release_edited`); a failed
    read is `github_unavailable` or `github_rejected`, and a refused edit `github_rejected`;
  - a retry starts from the read, and a confirmed retry of an unknown edit that finds the body it
    sent succeeds without editing twice;
  - the run history explains `github_release_missing` and `github_release_edited` in both
    interface languages.

### Correcting a published note, Slice B: Confluence pages

- The fourth part of #88, under
  [ADR-0046's 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form),
  parts 1, 2, and 6, with no migration and dbvault's confirmation of the lab's page (part 7):
  - a Confluence page takes a correction, picked by default: `GET /wiki/api/v2/pages/{id}?body-format=storage`
    of the page the corrected delivery recorded, then `PUT` of its next version with the title as
    read, the correction line and the note, and the reason with `releaseflow-action:{run}` as the
    version message;
  - it writes only over version 1 of a page the first delivery created, or a version whose message
    names the corrected delivery; a page that is gone or not current, a version somebody else
    saved, and Confluence's `409` are `confluence_page_edited`, with nothing written;
  - a failed read is `correction_read_failed`, or `confluence_rejected` when the token is refused;
    a refused write is `confluence_rejected`; a confirmed retry of an unknown write that finds its
    own message succeeds without writing twice;
  - the offer and the run read the recorded link the same way (`ConfluencePageLink`): a delivery
    that recorded no link to a page is not offered (`TARGET_UNKNOWN`, seventh in the amendment's
    order), nor is one that wrote a page on another Confluence site than the action's
    (`OTHER_SITE`, eighth); a run that meets either fails as `correction_target_unknown` or
    `correction_target_other_site` before any call. The site is compared as an origin, so a
    change of case or a trailing slash keeps it the same site;
  - the run history explains `confluence_page_edited`, `correction_target_unknown`,
    `correction_target_other_site`, and `correction_read_failed` in both interface languages.

### Correcting a published note, Slice B: Notion pages

- The fifth and last part of #88, under
  [ADR-0046's 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form),
  parts 1, 2, and 6, with no migration and dbvault's write to a throwaway page (part 7):
  - a Notion page takes a correction, picked by default: `GET /v1/pages/{id}` of the page the
    corrected delivery created, then `PATCH /v1/pages/{id}/markdown` with `replace_content`, on
    Notion-Version `2026-03-11`, of the correction line and the note. No marker is added;
  - it writes only while the integration is still the page's last editor; a page that is gone,
    no longer shared, in the trash, or archived, or that anybody else edited last, is
    `notion_page_edited`, with nothing written. Notion has no version to name in the write, so an
    edit between the read and the write is replaced, and Notion's page history keeps it;
  - a failed read is `correction_read_failed`, or `notion_rejected` when the token is refused; a
    refused write is `notion_rejected`; a confirmed retry of an unknown write reads again and
    writes the same content again, since nothing on the page names the call that wrote it;
  - the content is refused before any call as `notion_content_too_large` over Notion's 500 KB
    request limit or 5,000 blocks, and the reason is escaped for Notion's enhanced markdown, `_`
    included;
  - the offer and the run read the recorded link the same way (`NotionPageLink`): the page ID is
    the 32 hexadecimal digits at its end, for the `www.notion.so` and the `app.notion.com/p/`
    links alike; a delivery whose link has none is not offered (`TARGET_UNKNOWN`), and a run that
    meets one fails as `correction_target_unknown` before any call;
  - `LATER` is gone from the offer: every destination but Zendesk takes a correction;
  - the run history explains `notion_page_edited` in both interface languages.

### Notion-flavored Markdown v2

- #247, under [ADR-0024's 2026-12-24 amendment](adr/0024-notion-and-confluence-actions.md#amendment-2026-12-24-notion-flavored-markdown-v2),
  with no migration, dependency, or setting:
  - a delivery and a correction both name `markdown_version` `v2`; `RELEASEFLOW_NOTION_VERSION`
    stays `2026-03-11`;
  - `<` and `$` in a note's text are escaped outside code, autolinks, and link targets, and text
    already escaped is unchanged; an image inside a line becomes a link with its alt text;
  - the heading ReleaseFlow wrote, in English or Vietnamese, is left out of both writes;
  - the codes of the warnings Notion answers a correction with are logged, never their messages.
- The links Notion adds by itself to names such as `README.md` are removed since `V49` (#238, below).

### A public page's ETag names its build

- #204, with no migration and no new error code: every public changelog page's ETag is
  `"{entryId}-{revision}-{language}-{build}"`, so a deployment changes every tag once and a tag
  never names two different bodies, under
  [ADR-0046's 2026-12-16 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-16-the-build-in-a-public-pages-etag);
  - `{build}` is 12 hexadecimal digits of the SHA-256 of the version and commit in the JAR's
    `META-INF/build-info.properties`, which has no time; the tag does not spell out the version
    or the commit, though like the hashed asset URLs it can be matched against published
    releases; the image's build stage and the Release workflow record the commit, and any other
    build records `unknown`;
  - the Release workflow checks that the JAR's build information names the tag's version and
    commit.

### Words that may not be Vietnamese (V47)

- [ADR-0036, amended 2026-12-22](adr/0036-translation-glossary.md#amendment-2026-12-22-words-that-may-not-be-vietnamese)
  (#112, its first part), with Flyway `V47`:
  - each Vietnamese note and revision rendered or translated again keeps the words its
    translations may have left in another language: Latin, no Vietnamese syllable, and neither in
    the text DeepL was sent nor in the glossary; code spans, URLs, paths, identifiers, capitals,
    versions, and single letters are no words, a word that only begins with a capital is one, and a
    word a source word begins with is in it, as is a consonant and "y" whose "ies" form begins one;
  - the release page lists them under each note, with what they mean, in both interface
    languages, and a published release's page lists those of the revision each note shows; a
    correction's preview lists its own; the API gives `foreignWords` on notes, revisions, and
    correction previews, and `null` when not checked;
  - no public changelog page, feed, or Action delivery carries them, nothing is changed or
    blocked, and no provider is called;
  - the golden replay lists "skript" on exactly the six Vietnamese notes whose snapshots hold it.

### A step whatever the relevance (V48)

- [ADR-0035's 2026-12-25 amendment](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-25-a-step-is-printed-whatever-the-relevance)
  (#239), with Flyway `V48`:
  - the operator, contributor, and support presets print a migration step of any kind outside
    `{{^brief}}`, and the end-user preset a required or a conditional one, so a change that is
    brief for its audience keeps its step;
  - `V48` replacing a preset's template, main and per language, only where it is exactly the text
    shipped from 1.1.0 to 1.5.1; edited, 1.0.x, and custom templates, names, intents, footers, and
    the templates notes keep are untouched;
  - the page for a new audience opening with a template that leads with the headline and prints
    all four kinds, under the presets' labels in the Organization's output language;
  - no change to any AI or DeepL request.

### The links Notion adds (V49)

- [ADR-0024's 2026-12-31 amendment](adr/0024-notion-and-confluence-actions.md#amendment-2026-12-31-the-links-notion-adds)
  (#238), with Flyway `V49`:
  - after a Notion delivery or correction succeeded, a step of the worker's own that removes the links
    Notion added and the note doesn't have, taken only when no delivery can be claimed, and never
    changing how the delivery ended;
  - no call when the note holds no name Notion may link; otherwise reads only where one can be, at
    most 40 calls and one minute;
  - paragraphs, headings, list items, to-dos, quotes, and table rows repaired; any other block keeps
    its link and is counted;
  - the page read before every write, and the step ended for the whole page when anybody but the
    integration edited it last;
  - a correction waiting for a step under way, for five minutes at most, and dropping one that hadn't
    started;
  - the outcome on the Automation page in both interface languages, and in the API as `linkCleanup`.
- Tested against a stand-in, and tried on a real Notion workspace on 2026-12-31 and 2027-01-01. The
  trial found that code in a repaired block lost its red, so a run's colour is now sent only when it
  isn't `default`.

### Terms translated more than one way (V50)

- [ADR-0049](adr/0049-terms-translated-more-than-one-way.md#amendment-2027-01-01-the-term-check-before-its-code)
  (#112, its second part) and its
  [amendment of 2027-01-02](adr/0049-terms-translated-more-than-one-way.md#amendment-2027-01-02-what-the-first-real-answers-showed),
  with Flyway `V50`:
  - an administrator asking, on the page of an approved or published release or through the API, for one
    AI request that compares the texts its notes print in one language with their translations;
  - what it would send shown first: the texts, the provider, an estimate of the input tokens, and every
    text left out with its reason; an estimate that grew, or one over
    `RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`, refused before anything is sent;
  - each term and form of the answer kept only where the cited texts hold them, and a term the glossary
    holds named apart;
  - each way a term was translated offered to the glossary: a link that names the check and two places in
    it, never words, and fills in the glossary's own form, which a person saves;
  - a failure kept with its reason and its reported tokens, and never asked again on its own;
  - the newest result kept, on the page and in the API, until a newer check succeeds;
  - five minutes for a check, or `RELEASEFLOW_AI_TIMEOUT` when that is longer;
  - nothing of it on a public changelog page, in its feed, or in an Action delivery.
- Tested against stand-ins, and answered by gpt-6-luna on 2027-01-02: three times each for the Vietnamese
  notes of dbvault's v1.4.0 and v0.2.0. All six answers were complete and could be read. No other model has
  answered it. A golden test holds the request and the result to the first answer for each release.

### An answer without a summary

- The parser half of #245
  ([ADR-0013's 2026-12-25 amendment](adr/0013-context-sufficiency-and-duplicates.md#amendment-2026-12-25-an-answer-that-cannot-say-what-changed)),
  with no migration and no change to the request:
  - an AI answer whose `what_changed` is empty recorded as succeeded when the context is
    insufficient, with its score, its reasons, and `NO_AI_SUMMARY`, and nothing else: the rules'
    category and flags stay, and review is forced;
  - the same answer still a failure when the context is sufficient, or when it answers a request
    for missing narratives;
  - such a change never listed among those with missing narratives and never asked about again,
    before or after a person writes its summary, and in every audience's note.
- The prompt half ([ADR-0013](adr/0013-context-sufficiency-and-duplicates.md#amendment-2026-12-31-the-ai-is-told-what-to-answer-without-evidence)
  and [ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-a-change-with-too-little-evidence-stays-in-every-note),
  amended 2026-12-31): the AI is asked to restate a bare title, not to call a change breaking only for
  lack of evidence, and to answer `brief`, never `none`, when it can't tell whether an audience is
  concerned. gpt-6-luna answered the final prompt for all 101 changes of dbvault on 2027-01-02, three
  times each, a title of only "fix" among them. No answer was unusable.

### A narrative's closing filler

- The first part of
  [ADR-0035's 2026-12-23 amendment](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-23-a-narratives-closing-sentence-that-only-says-nothing-needs-doing)
  (#113), with no migration:
  - an AI narrative's closing sentence that only says nothing needs doing is left out of the
    narrative when the AI classifies a change or writes its missing narratives; never the only
    sentence, never one that says more, "manual", "immediate", or "at this stage", never on a
    breaking change or one with a migration step, and never a headline, a limitation, or a
    person's words;
  - the sentence is kept beside the narrative as `leftOut`, shown on the change page in both
    interface languages and in the changes API, and cleared by Edit summary; it never reaches a
    note, DeepL, or the AI;
  - measured on gpt-4.1's recorded answers: 102 distinct sentences from 294 of 3,410 bodies,
    the same in the Java rule as in the scan. Measured again on gpt-6-luna's 303 answers of
    2027-01-02: none of 934 narratives ended in such a sentence, so there was nothing to leave out.
- #113's code spans are asked for, in the prompt revised on 2027-01-01: a name that the evidence
  writes in code stays in code in the neutral summary, the headline, and the body. ReleaseFlow doesn't check it.
- #113's limitation that restates a narrative stays, by decision: the end-user note prints no
  limitations, and in the other notes someone who skims finds it on its own line
  ([ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-the-passage-a-narrative-rests-on)).

### Narratives beside their evidence

- The first part of #111: on a release's Review tab, in review or approved,
  **Narratives (n of m)**, which counts those with words in them, under each change shows every active audience's narrative beside the change's evidence:
  - what changed, its limitations and migration step, and its changed files, all counted: the
    first ten, up to ninety more under **Show n more**, and for a longer list a line, before
    any path, that it is cut, with a link to every file; or why the files are not there. A change of 999 files, the most a source hands over, makes a 330 KB panel uncut and
    about 37 KB cut;
  - its description, folded, up to 4,000 characters;
  - on a wide screen, that evidence beside the narratives in a column that stays in view and
    scrolls on its own, with the keyboard too;
  - for each audience, the relevance its note reads the change with, the sentence left out,
    and whether the change reaches the note, from the note's own rule; a missing narrative
    says what the note shows instead;
  - a person's edit named once; retired audiences are not listed;
  - plain, escaped text, no extra query (30 statements for a release of 25 changes, before and
    after), no API field, no AI call, and nothing it decides or blocks.
- The second part of #111
  ([ADR-0035's 2026-12-31 amendment](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-the-passage-a-narrative-rests-on)),
  with no migration:
  - the AI quotes the one passage that best supports each narrative's headline, and ReleaseFlow looks
    for it in what it sent;
  - a narrative without one adds `NARRATIVE_EVIDENCE_MISSING`, except one asked for later, which only
    says so beside itself;
  - the passage, or its absence, under the narrative in the Change Inbox and on the Review tab, and as
    `evidence` in the changes API; never in a note, a translation, or an Action;
  - an edit keeps it only beside a narrative the person left alone;
  - gpt-6-luna's 36 answers of 2027-01-01 to the first wording, three for each of twelve changes, all
    had their evidence. The prompt was then revised in five places: the order a relevance is decided
    in, the passage, a headline without a final period, no remark that nothing needs doing or no step is
    given, and #113's code spans;
  - the round: gpt-6-luna answered all 101 changes three times with the revised prompt. None of the 303
    answers was cut off, late, or unusable. Of 924 narratives, one has no evidence, no headline ends
    in a period, and 12 remark that no step is given. 711 of 735 technical names are in code. In 116 of
    417 cases the three answers don't agree on the relevance;
  - a filter leaves that remark out of narratives and limitations, in English and Vietnamese, and keeps
    the rest of its sentence. It reads only the answer, so no request changes (#113);
  - the round also set the security flag on ordinary features, and called four features breaking for
    their own limits. The prompt now judges both flags by what existed before the change
    ([ADR-0037's 2027-01-02 amendment](adr/0037-security-changes-and-release-note-structure.md#amendment-2027-01-02-both-flags-are-judged-by-what-existed-before-the-change)).
    That wording is final;
  - the final round, of 2027-01-02: gpt-6-luna answered all 101 changes three times with the prompt as
    1.6.0 sends it, and no answer was cut off, late, or unusable. The security flag is in 29 answers,
    71 before, and the breaking flag in 35, 34 before, of which three are wrong and four name no step.
    61 answers ask for a review, 84 before. Of 934 narratives, one has no evidence, and 791 of 817
    technical names are in code. Relevances are `full` more often, 493 against 448, and in 115 of 417
    cases the three answers don't agree on one.
- The trigger can't catch a wrong conclusion beside a right quotation, and nothing marks a claim that
  only one narrative makes.

### An output limit for classification

- #241 ([ADR-0049's 2026-12-31 amendment](adr/0049-terms-translated-more-than-one-way.md#amendment-2026-12-31-classification-has-the-same-output-limit)):
  every classification request limits its answer to 16,000 tokens, the one sent again without the
  temperature included. An answer cut off there is a failure, as before.

### One AI request for more than classification

- The first slice of #112's second half
  ([ADR-0049's 2027-01-01 amendment](adr/0049-terms-translated-more-than-one-way.md#amendment-2027-01-01-the-term-check-before-its-code)),
  with no migration: each AI provider class sends any request the same way, and classification and
  the term check both use it. No classification request changes.

### A change's files

- #242, with no migration and no API change: the Change Inbox lists at most a hundred of a
  change's files and says how many it leaves out; a page of the change's files, which any member
  can read, lists them all, and both the Inbox and the Narratives panel link to it.
- The **Review required** list still names every sensitive file.

## In progress

- ADR-0046's Slice B for 1.5.0, as
  [its 2026-12-13 amendment](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form)
  decides it. Messages, first deliveries, translating a published note again, and GitHub
  Release, Confluence, and Notion corrections are in place (above); part 8's acceptance on the
  lab remains, with the release that carries them (#88). Zendesk stays out.

## Planned

Nothing else is planned beyond the slices above. New work starts from the
deliberately deferred list below, one reviewed slice at a time.

## Deliberately deferred

- An account that belongs to several Organizations, transferring what a removed person
  made to someone else, and erasing a person's name from the history.
- Source providers other than GitHub, GitLab, Linear, and Jira Cloud (Jira
  Server or Data Center), Jira webhooks, and automatic AI retries.
- GitLab group-level webhooks, Linear projects and cycles, linked context from
  more than one Jira source or Linear team per Project, Jira issue types and
  statuses as classification signals, folding suggestions from a lower, release-scoped
  similarity (ADR-0041, amended 2026-11-30), and queues or retries for work other than
  enrichment, imports, polls, translation, glossary syncs, reads at review, and the
  automation outbox and actions.
- Validating a repository with GitHub when it is connected, recognising a renamed or
  moved repository as the source it was, deleting a source with its changes, secret or
  token rotation reminders, and alerts on a quiet source.
- Interface languages other than English and Vietnamese, a language picker for
  anonymous pages (they follow `Accept-Language`), an RSS feed whose channel
  title and description follow the reader rather than staying English, localized
  dates and numbers beyond what the bundle's own patterns give, translation
  providers other than DeepL, and asynchronous note generation.
- A glossary per Project, deleting an Organization's DeepL glossary, and an untranslated
  guard for Latin-script languages other than Vietnamese.
- Automation actions other than GitHub Releases, Slack, email, the public
  changelog, Notion, Confluence Cloud, Microsoft Teams, and Zendesk.
- Confluence Data Center, Confluence OAuth, and reading a Notion, Confluence, or
  Zendesk page back to recognise one a previous run wrote.
- Office 365 connectors, sovereign-cloud Teams endpoints, Graph bots, and
  Entra-authenticated Teams flows; Zendesk API tokens in place of OAuth.
- Client-rendered pages, JavaScript bundling, JavaScript unit tests (what is left
  in `app.js` only means anything in a page, which the browser suite drives),
  and publishing to any registry other than this repository's own on GHCR.
- A multi-architecture image (the published one is amd64 only, so Apple silicon runs the
  quickstart under emulation), a PowerShell quickstart, interactive quickstart setup, and
  quickstart TLS, backups, or upgrades that skip downloading the new bundle.
- Alerting, durable metric storage, a retention policy beyond the demo's seven
  days, and access control for the demo dashboards; per-Organization analytics,
  which need a product feature with an authorization story rather than a metric
  label.
- A release that collects changes from more than one Project.
- Change Inbox pagination and search.
- A dashboard beyond one Project at a time, and figures on it that are not counts.
- Comments on a review, reviewer roles, and bulk review.
- Item reordering.
- Unpublishing a release or withdrawing a public changelog entry; ADR-0046 corrects a
  published note with a new revision and decides neither.
- Deleting an audience together with its notes, archiving its published notes, and asking
  the AI for a returning audience's missing narratives without a person asking.
