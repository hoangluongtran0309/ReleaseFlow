# Operations

Running ReleaseFlow, watching it, and installing a published version. Every variable is
listed in [Configuration](configuration.md).

## Run with Docker Compose

`docker-compose.demo.yml` builds the application image from this checkout and runs
it with PostgreSQL 17, Prometheus, and Grafana for local evaluation; it is not a
production deployment. [Run the demo stack](getting-started.md#run-the-demo-stack) shows
how to start it, and the [Quickstart](getting-started.md#quickstart) runs a released
version without building it.

Compose refuses to start until `RELEASEFLOW_DB_PASSWORD`,
`RELEASEFLOW_CREDENTIAL_MASTER_KEY`, and `RELEASEFLOW_GRAFANA_PASSWORD` are set.
The application listens on `http://127.0.0.1:8080` (change it with
`RELEASEFLOW_HTTP_PORT`), the operations dashboard on `http://127.0.0.1:3000`
and Prometheus on `http://127.0.0.1:9090`. The database port and the
management port are not published. The container runs as UID `65534`, and its
health check calls the management port.
`docker compose -f docker-compose.demo.yml down --volumes` removes the demo data.

## Health and metrics

Actuator answers on its own port — 8081 on loopback by default, set with
`RELEASEFLOW_MANAGEMENT_PORT` and `RELEASEFLOW_MANAGEMENT_ADDRESS` — and serves
exactly two things there: `GET /actuator/health`, without component details, and
`GET /actuator/prometheus`. Everything else is refused, and the application port
serves none of it. Keep that port private; it is not a product endpoint.

Four metrics answer the operational questions, and every label comes from a
finite set:

| Metric | Labels | What it answers |
| --- | --- | --- |
| `releaseflow_classification_completed_total` | `needs_human_review` | How much is classified, and how much of it still needs a person |
| `releaseflow_classification_collect_to_complete_seconds` | — | How long a change waits between arriving and being classified |
| `releaseflow_classification_provider_requests_total` | `provider`, `outcome` | How often the AI refuses or cannot be read |
| `releaseflow_automation_action_executions_total` | `trigger`, `outcome` | How deliveries end, with unknown kept apart from failed; `trigger` is `release_published`, `manual`, `scheduled_cron`, `upcoming_release_reminder`, `external_webhook`, or `correction` |

**No label ever carries an Organization, Project, release, rule, run, action,
model, external reference, or error text.** Metrics are a deployment-wide view; a
question about one Organization is a product feature, not a label. Every series
exists from startup at zero, so a panel reads zero rather than "no data".

The demo stack provisions a *ReleaseFlow Operations* dashboard in Grafana with seven
panels: changes needing human review, classification throughput, time from a change
arriving to its classification, AI provider error rate, action failure rate by trigger,
deliveries nobody could confirm, and whether Prometheus can reach the application.
Prometheus keeps seven days of history. Alerting,
durable storage, a retention policy, and access control are a real deployment's
own to bring. See [ADR-0026](adr/0026-deployment-observability.md).

![The ReleaseFlow Operations dashboard in Grafana, over 24 hours](assets/operations/o-1-grafana.webp)

## Container image

The `Dockerfile` builds the JAR in a JDK stage and copies it into a Temurin 21 JRE image
that runs as UID/GID `65534`; its health check calls the management port. Build it on
its own with `docker build .`. The image reads the same `RELEASEFLOW_*` environment
variables as `./mvnw spring-boot:run`, and needs a PostgreSQL database it can reach.
Serve it behind HTTPS and set `RELEASEFLOW_SESSION_COOKIE_SECURE=true` and
`RELEASEFLOW_PUBLIC_BASE_URL` to the public address.

## Deploying to production

The quickstart and the demo stack run on one machine for evaluation. A deployment other
people rely on needs the following, and ReleaseFlow provides none of it itself.

**HTTPS and a reverse proxy.** Terminate TLS at a reverse proxy in front of the
application port and set:

```bash
RELEASEFLOW_PUBLIC_BASE_URL=https://releaseflow.example.com
RELEASEFLOW_SESSION_COOKIE_SECURE=true
SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=web-server
```

Have the proxy overwrite `X-Forwarded-Proto` and `X-Forwarded-Host` with the public
scheme and host. Tomcat uses them to mark cookies `Secure` and for any absolute address
it builds. Redirects are relative, so the browser resolves them against the public
address. Serve ReleaseFlow at the root of that address: deployment under a path, using
`X-Forwarded-Prefix`, is not supported.

Tomcat trusts private and loopback proxy addresses by default. If your proxy runs
elsewhere, configure `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` for its address.
For a Compose deployment, add the forwarded-header strategy to the `app` service's
`environment`. The deprecated `SERVER_FORWARD_HEADERS_STRATEGY` still works but logs no
warning, so move to the new name now: remove the old variable before setting its
replacement, because setting both stops startup.

**What the internet reaches.** Providers need `/webhooks/`, and anonymous readers need
`/changelog/` if you publish a public changelog. Your own people need the rest, which can
stay behind a VPN or an allowlist. Once your Organization exists, refuse `/register` and
`POST /api/registrations` at the proxy, because
[registration stays open](workspace.md#registration). Never route the management port
through the proxy.

**Caching.** Pages and the API answer `Cache-Control: no-store`; never cache them at the
proxy, whatever it does by default. The public changelog sets its own lifetimes, five minutes
for its pages and a day for an earlier revision, and a cache in front may keep them that long.
Each stylesheet, script, and image a page links sits under `/css/`, `/js/`, `/svg/`, or
`/webjars/` at a URL that carries the hash of its content, such as
`/css/application-3f2a….css`, and answers `Cache-Control: max-age=31536000, public,
immutable`: a proxy or CDN may keep it as long as it likes, because a changed file gets a new
URL. Pass `Cache-Control` through as ReleaseFlow sends it. The same path without its hash
still answers, with `no-store`, and so does a page cached before an upgrade that names a hash
the new version no longer has: it gets the current file, so a cached page never loses its
styles. A trailing slash answers as the same path without it, as it always has; anything else
under those paths is `404`.

**Webhooks.** ReleaseFlow has no inbound rate limit either: a webhook request is bounded
only by the 1 MiB body limit, checked first. A refused delivery to a known source's path
is counted on the source's page, coalesced to about one row update per source per second
however many arrive ([ADR-0042](adr/0042-source-lifecycle-and-health.md)), but each one
still costs a lookup and a signature check. If you expect floods, limit `/webhooks/**` at
the proxy.

**Signing in.** ReleaseFlow does not limit failed sign-in attempts, so rate-limit
`POST /login` at the proxy. Sessions live in the application's memory: a restart signs
everybody out.

**One instance.** The background workers claim their work with `FOR UPDATE SKIP LOCKED`
and are written to run in every instance
([ADR-0008](adr/0008-durable-change-processing.md)), but sessions are not shared between
instances and nothing in CI runs more than one. Run a single instance unless you have
tested more behind sticky sessions.

**Background workers.** Each background worker runs on a scheduling thread of its own, so
a delivery waiting on a slow destination or a long import never holds up the others. A
worker still takes its own jobs one at a time: a held delivery delays the deliveries behind
it until its timeout ends it.

**The database.** Every test and both Compose stacks run PostgreSQL 17. Give ReleaseFlow
a database of its own, owned by the user it connects as: Flyway creates the tables,
constraints, and triggers when the application starts.

**Backups.** Back up the database and `RELEASEFLOW_CREDENTIAL_MASTER_KEY` together, and
store them apart. A database restored without its key still starts, but every stored
secret is unreadable. Access tokens and action secrets can be entered again. A source's
webhook secret is refused at every delivery with `401 webhook_signature_invalid`, and the
log says `Could not decrypt the webhook secret of source …`, until it is
[rotated](sources.md#rotate-a-webhook-secret) and the new one given to the provider. Restore a whole dump into an empty
database:

```bash
pg_dump --format=custom --file=releaseflow.dump releaseflow
createdb restored && pg_restore --dbname=restored --no-owner releaseflow.dump
```

`pg_restore` creates the triggers that freeze published releases after it has loaded the
data. Restoring the data alone into a database the application has already migrated is
refused by those triggers for every release past its draft.

**Upgrades.** A newer version migrates the schema forward when it starts, and no
migration can be undone. Take a backup first; going back means restoring that backup
with the older version, never starting the older version against the migrated database.

### Upgrading to 1.6.0

Back up, stop the older version, and start 1.6.0 as [Upgrading to 1.5.0](#upgrading-to-150)
describes. Coming from 1.4.x, everything there applies too.

1.6.0 adds three migrations. **`V48`** changes what your release notes print. An audience for
which a change is only `brief` now reads its migration step too, and the end-user preset prints a
step that applies only to some readers, under **If it applies to you**
([ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-25-a-step-is-printed-whatever-the-relevance)).

- **What it replaces.** The template of a preset audience (`operator`, `contributor`, `end_user`,
  `support`), and each of its language templates, where the text is exactly the one shipped from
  1.1.0 to 1.5.1. A retired preset is included. Names, intents, and footers stay.
- **What it leaves.** A template that differs by even one character, one from 1.0.x, and every
  custom audience's, even one identical to a preset's.
- **It can't tell a template you never opened from one you read and kept on purpose.** If you
  want a preset as it was, copy its template before you upgrade and write it back on the Audiences
  page afterwards. Nothing replaces it again.
- **Audiences you added on the Audiences page keep a template that prints no step**, if they still
  have the one the page started them with. Custom and edited templates need their step lines moved by
  hand: [Upgrading custom audience templates](release-notes.md#upgrading-custom-audience-templates)
  shows them.
- **Notes keep the template they were approved with**, published or not. To give an approved release
  the new one, return it to draft and approve it again, which drops its decisions and any edited
  notes.

**`V49`** adds empty columns for what became of
[the links Notion adds](automation.md#the-links-notion-adds) to a page, which 1.6.0 removes after it
delivers or corrects one. Removing them needs the Notion integration's **Read content** and **Update
content** capabilities. Without them a page is delivered as before, its links stay, and the run says
so. Pages already in Notion aren't touched.

**`V50`** adds an empty table for
[term checks](release-notes.md#terms-translated-more-than-one-way). With an AI provider configured,
the page of an approved or published release offers administrators a check, which sends the texts its
notes print, with their translations, to that provider. Nothing is sent until somebody asks.

**Every classification request to the AI changes.** The AI now quotes a passage of the change for each
narrative, is asked to judge the breaking and security flags by what existed before the change, and has
an output limit of 16,000 tokens. So an answer is a little longer, and more changes may need review. Changes already classified
are not asked about again ([AI classification and summaries](changes.md#ai-classification-and-summaries)).

No DeepL request changes. One setting is new and optional: `RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`,
`40000` by default, is the largest check an administrator may ask for. Going back to 1.5.x takes the
backup from before the upgrade.

### Upgrading to 1.5.0

1. Back up the database and `RELEASEFLOW_CREDENTIAL_MASTER_KEY` together, as
   [Backups](#deploying-to-production) says.
2. Stop 1.4.x. Never run 1.4.x and 1.5.0 against the same database.
3. Start 1.5.0, as the [Quickstart](getting-started.md#quickstart) upgrades or with your own
   deployment's image; it migrates the database before it serves anything.
4. Check that `/actuator/health` on the management port answers `UP`
   ([Health and metrics](#health-and-metrics)).

1.5.0 adds three migrations, `V45` to `V47`:

- **`V45`** creates the history of every [review](changes.md#human-review) and copies into it
  one entry for each change reviewed before the upgrade, so it takes longer the more changes
  have been reviewed. The entry is the change's latest review only: earlier reviews aren't
  recovered, and the entry holds no release decision. It also adds a trigger that refuses to
  commit a review without its history entry.
- **`V46`** and **`V47`** add empty columns: the SHA-256 of each body a GitHub Release action
  sends, and the words a Vietnamese note may have left in another language. Neither is filled
  in for what came before.

To time the migrations on your data first, restore the backup into a database of its own and
start 1.5.0 against it on a network that reaches nothing else, such as a Docker network marked
`internal`. That copy holds your real credentials, and its background workers start with it:
they would process pending changes with your sources and AI provider, run due imports and Jira
reads, read linked issues, translate with DeepL, run pending deliveries, and give each schedule
that came due its catch-up run.

**Going back to 1.4.x** takes the backup from before the upgrade. Stop 1.5.0, restore the
backup into an empty database, and start 1.4.x with the same
`RELEASEFLOW_CREDENTIAL_MASTER_KEY`. Everything written since the backup is lost. Restoring
doesn't take back what 1.5.0 published or sent, and the restored database doesn't know about
it, so a delivery that was still pending in the backup can be sent a second time.

Don't start 1.4.x on the upgraded database. It starts, with only a Flyway warning in the log,
but reviewing a change, deciding one inside a release, folding a tracker change that adds a
flag to the code change, and editing a Vietnamese note that 1.5.0 checked all fail. The error
page asks the person to try again without saying why, and trying again fails the same way.
Nothing is saved half-way.

**Settings.** No variable is new or renamed. Two cover a little more:

- `RELEASEFLOW_AUTOMATION_TIMEOUT` now bounds email deliveries too, and a connection must open
  within half of it. A mail server that stopped answering used to hold the worker until the
  server itself gave up.
- `RELEASEFLOW_GITHUB_TIMEOUT` also gives a connection to GitHub half of its time to open.

**What people and callers see change.**

- An action whose request never reached its destination ends `FAILED` with
  `destination_unreachable` instead of `UNKNOWN`, and runs again without a confirmed duplicate.
- The correction offer no longer gives `LATER` or `ONLY_SKIPPED`. Its items have `kind`,
  `CORRECTION` or `FIRST_DELIVERY`, and an action nothing in the release concerns is
  `NOTHING_FOR_AUDIENCE`. Change a caller that matches either old value before upgrading.
- Every public changelog `ETag` now depends on the build, so it changes once whenever a new
  build is deployed, 1.5.0 first, and a cache in front revalidates each page once.
- [Delivering a correction](automation.md#delivering-a-correction) needs more rights than
  publishing: a scoped Confluence API token also needs `read:page:confluence`, and a Notion
  integration the **Read content** and **Update content** capabilities. Enabling a rule checks
  neither. Without them the correction fails as `confluence_rejected` or `notion_rejected`
  before it writes anything, so the published page stays as it was; grant the right and retry
  the run. Deliveries at publication need nothing new.

### Upgrading with a reasoning model

From 1.1.0 every classification request asks for the same temperature, `0` unless
`RELEASEFLOW_AI_TEMPERATURE` names another
([ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md),
[ADR-0038](adr/0038-configurable-ai-temperature.md)); 1.0 sent none. A model that accepts
only its default temperature refuses a request that names one: OpenAI's reasoning models,
such as o4-mini and `gpt-6-luna`, do, and so did Claude models released after Opus 4.6 until
Anthropic requests stopped carrying a temperature (see [Upgrading with Anthropic](#upgrading-with-anthropic)).

**No action is needed.** When the provider refuses the temperature, ReleaseFlow sends the
same request once more without it, and leaves it out of every later request until it
restarts ([ADR-0039](adr/0039-ai-temperature-fallback.md)). The log says so once:

```text
OpenAI model o4-mini refused the temperature, so requests leave it out until ReleaseFlow restarts. Set RELEASEFLOW_AI_TEMPERATURE=default to avoid the first refusal.
```

Each start costs one refused request. To skip it, set:

```bash
RELEASEFLOW_AI_TEMPERATURE=default
```

Requests then leave the temperature out from the first, as every request did before. With
Docker Compose, put it in the `.env` beside the Compose file, which forwards it and sends `0`
when it is not set. A deployment whose model accepts a temperature sends `0` and sees no
refusal.

### Moving to another OpenAI model

OpenAI retires models. GPT-4.1, GPT-4.1 mini, GPT-4o, and GPT-4o mini shut down on 14 January
2027, and OpenAI recommends `gpt-6-luna` instead; see
[OpenAI's deprecations](https://developers.openai.com/api/docs/deprecations). ReleaseFlow
never switches models by itself. Once the model is gone, each new change keeps the rules'
result, is marked **AI classification failed**, and waits for review.

Before that date, set the new model and restart ReleaseFlow:

```bash
RELEASEFLOW_OPENAI_MODEL=gpt-6-luna
RELEASEFLOW_AI_TEMPERATURE=default
```

With Docker Compose, change both lines in the `.env` beside the Compose file, replacing any older
value, then run `bash quickstart.sh` again for the quickstart bundle, or your usual
`docker compose up -d`. `docker compose restart` is not enough: it keeps the old values.

`gpt-6-luna` refuses the temperature `0` that ReleaseFlow sends by default. Without the second
line it still works, but each start costs one refused request and a warning in the log.

- Changes already classified, and published notes, stay as they are.
- A change that failed while the model was unavailable can be sent again with **Retry with AI**
  in the Change Inbox, as long as nobody has reviewed it.
- Another model words things differently and may flag more changes for review. Read the first
  release's notes with extra care.

### Upgrading with Anthropic

From 1.3.0 ReleaseFlow calls Claude with Anthropic API version `2026-10-21`, which takes no
temperature ([ADR-0045](adr/0045-anthropic-api-version-2026-10-21.md)). For a deployment
with `RELEASEFLOW_AI_PROVIDER=anthropic`:

- **No setting needs to change.** Requests carry no temperature, whatever
  `RELEASEFLOW_AI_TEMPERATURE` says. A number other than `0` logs one warning at startup and
  can be removed:

  ```text
  RELEASEFLOW_AI_TEMPERATURE is ignored for anthropic: Anthropic API version 2026-10-21 takes no temperature, so Claude samples with its default. Remove the setting to silence this warning.
  ```

- **On Claude 4.7 and later, classification samples as before.** The first request after
  each start is no longer refused for its temperature, so its warning goes away.
- **On Claude 4.6 and earlier** (such as Sonnet 4.6, Opus 4.6, or Haiku 4.5),
  classification runs at the model's default temperature, `1.0`, instead of `0`, so notes
  vary more between runs than on 1.2: a change classified again may be worded differently,
  or, where its evidence is thin, get another category. No setting brings `0` back on
  Anthropic; OpenAI and DeepSeek still take it. Rules, mandatory review, and one request per
  change are unchanged.
- **The API key is sent as `Authorization: Bearer <key>`** instead of `x-api-key`, with
  `anthropic-version: 2026-10-21`. A proxy or gateway at `RELEASEFLOW_ANTHROPIC_BASE_URL` that
  reads or sets `x-api-key`, or checks `anthropic-version`, must accept these before the
  upgrade; one that forwards to Amazon Bedrock accepts `2026-10-21` only for Claude 4.7 and
  later. The Claude API itself accepts either header.

The Anthropic SDK inside the JAR and the image is now under the Apache License 2.0 instead of
MIT. It ships no `NOTICE` file, and its licence files stay inside its jars.

### Upgrading to the glossary

The version that adds the [glossary](release-notes.md#glossary) (Flyway `V33`) changes
nothing until an administrator adds a term: an Organization without one sends DeepL the
same requests as before, and no note is translated again. To keep terms after upgrading:

1. Open **Glossary**, tick the suggested terms your readers keep in English, and keep
   any others, one per entry as they should appear. Add a fixed translation for a term
   that should always become the same words in one language.
2. Return an approved release to draft and approve it again, or approve the next one:
   translations made from then on use the glossary. Published notes never change.
3. Check the release page: each language says whether the glossary was **Sent with every
   translation**. That means DeepL received it, not that every term was kept, so read the
   notes, and add a phrase DeepL translated, such as `container images`, as its own kept
   term.

**On DeepL API Free, one Organization gets the glossary.** ReleaseFlow uses one DeepL
glossary per Organization, and an API Free account holds only as many as its plan allows:
one, when this was tested. The first Organization to sync uses it; every other
Organization's sync fails with `quota_exceeded` and its notes are translated without a
glossary, which its release page and Glossary page say. A deployment that serves several
Organizations with glossaries needs a DeepL plan that holds that many. A glossary created
in the account by anything else takes a slot too.

## Published artifacts

ReleaseFlow's own releases, as opposed to the ones it writes notes for, listed on the
[Releases page](https://github.com/hoangluongtran0309/ReleaseFlow/releases). This
section describes what the `Release` workflow publishes for each tag.

A release is a tag, and the tag is the version: `pom.xml` holds only the
`0.0.0-SNAPSHOT` placeholder in `${revision}`, and the `Release` workflow builds the tagged commit with `-Drevision=<version>`.
Pushing `v<version>` runs that workflow, which refuses a tag that is not an
ancestor of `main`, or one that `CHANGELOG.md` has no dated entry for — so a
mistaken tag fails rather than ships. It then runs the whole suite again, checks
the JAR carries the version, builds and scans the image, and publishes:

- `releaseflow-<version>.jar`, the executable JAR;
- `releaseflow-<version>-sbom.cdx.json`, a CycloneDX SBOM of the image, which
  lists the Java dependencies and the base image's packages together;
- `compose.yaml` and `quickstart.sh`, the [Quickstart](getting-started.md#quickstart) bundle, with
  the image pinned to the digest this release pushed;
- `SHA256SUMS`, `LICENSE` and `NOTICE`;
- the image on GHCR, tagged `<version>`, `<major>.<minor>`, `<major>` and
  `latest`;
- a provenance attestation for the image, the JAR, and the quickstart bundle;
- a GitHub release whose notes are the version's `CHANGELOG.md` entry, followed by the
  image digest, the quickstart commands, and how to verify the downloads.

A `v<version>-rc.<n>` tag on `release/<version>` or `hotfix/<version>` publishes a
release candidate the same way, marked as a pre-release, with the image tagged only
`<version>-rc.<n>` so nothing that follows `latest` moves to it. The workflow can also
be started by hand for a tag that already exists.

To cut a release, see [Releasing](../CONTRIBUTING.md#releasing): two commands,
`scripts/release.sh start <version>` and, once its pull request is merged,
`scripts/release.sh finish <version>`.

Check what you downloaded:

```bash
sha256sum --check SHA256SUMS
gh attestation verify releaseflow-<version>.jar \
    --repo hoangluongtran0309/ReleaseFlow
```

Pin a deployment to the digest rather than to a moving tag:

```bash
docker pull ghcr.io/hoangluongtran0309/releaseflow@sha256:<digest>
```
