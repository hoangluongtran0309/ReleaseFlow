# ADR-0035: Notes bound to their evidence, and a selection per audience

- Status: Accepted
- Date: 2026-10-26
- Amends: [ADR-0009](0009-automatic-ai-classification.md), for what the AI request sends
  and returns, and [ADR-0011](0011-audience-release-notes.md), for narratives, the
  digest, template variables, and presets
- Amended: 2026-11-19, for an action whose note has nothing for its audience; see
  [the amendment](#amendment-2026-11-19-an-action-whose-note-has-nothing-for-its-audience),
  2026-12-23, for a narrative's closing sentence that only says nothing needs doing; see
  [the amendment](#amendment-2026-12-23-a-narratives-closing-sentence-that-only-says-nothing-needs-doing),
  2026-12-25, for what counts as breaking; see
  [the amendment](#amendment-2026-12-25-a-change-that-stops-a-working-setup-until-someone-acts-is-breaking),
  2026-12-25, for a migration step printed whatever the relevance; see
  [the amendment](#amendment-2026-12-25-a-step-is-printed-whatever-the-relevance),
  2026-12-25, for a change the AI could not summarize; see
  [the amendment](#amendment-2026-12-25-a-change-the-ai-could-not-summarize),
  2026-12-31, for the passage a narrative rests on; see
  [the amendment](#amendment-2026-12-31-the-passage-a-narrative-rests-on),
  and 2026-12-31, for a change with too little evidence; see
  [the amendment](#amendment-2026-12-31-a-change-with-too-little-evidence-stays-in-every-note)

## Context

Notes published from dbvault, the project used to test ReleaseFlow end to end, state
things their evidence does not hold
([#15](https://github.com/hoangluongtran0309/ReleaseFlow/issues/15)):

- consequences nobody described: a CLI change "blocks startup" and asks readers to
  "restore service", or no longer "crashes" where it only reported an internal error;
- places in the product: a console language "chosen through your browser", where it is
  chosen with a link and the browser is only the fallback;
- another project's changelog: a Gradle step, quoted by a dependency update, offered to
  a Maven project;
- code a tracker issue never changed: a Linear issue "added a dependabot.yml file";
- a fact turned into reassurance: "No direct action is required", where the evidence says
  that existing passwords keep the old scheme until each target is next saved;
- remarks about the gap itself ("technical specifics are limited in this summary"), and
  an item whose whole text is "fix".

The prompt forbids adding facts only for narratives, and the model knows nothing of the
product beyond the pull request. `migration_step` is "what to do when upgrading", so it
covers both what must be done and what is merely advisable. Every change is sent as a
`pull_request`, a Jira or Linear issue included. Nothing marks text quoted from upstream.
A change without a summary falls back to its title, however short.

Separately, an audience changes only one sentence of a note
([#16](https://github.com/hoangluongtran0309/ReleaseFlow/issues/16)). Every change appears
in every audience's note, the bold line is always `whatChanged`, and the counts are the
same. dbvault v1.1.0's end-user note lists the pinning of container base images by digest,
followed by "No changes will be seen while using the product".

Both concern the one AI request per change and the digest that renders its answer, so
they are decided together and the response contract changes once.

## Decision

### What the AI is told

- **A Project has a context**: optional plain text of at most 2000 characters that
  administrators write and members can read. It says what the product is made of (what is
  a client, what is a server), where settings live, how people reach its features, and
  what stays in English by design. It is managed on its own page, linked from the
  Project's card like its sensitive paths, and through `GET` and
  `PUT /api/projects/{projectId}/context`.
  - Every AI request for one of the Project's changes sends it as `project_context`. The
    prompt treats it as facts about the product from an administrator, never as
    instructions about the answer.
  - Like a Project's sensitive paths ([ADR-0014](0014-project-sensitive-paths.md)), an
    edit applies to changes classified afterwards. Nothing is classified again.
  - It is also DeepL's `context` for the Project's translations. DeepL does not translate
    or bill it, and the translation input hash includes it, so an edit is picked up at
    the next approval and unchanged input is still never sent twice.
- **The request says what kind of item it describes.** The user message names it
  `change`, with `kind` set to `code_change` for a GitHub pull request or a GitLab merge
  request, and `tracker_issue` for a Jira or Linear issue. A tracker issue is a record of
  work: the prompt forbids naming files, code, or configuration it changed unless its own
  text does.
- **The prompt forbids, for every field and not only narratives:**
  - consequences the input does not state, such as a crash, a hang, an outage, a blocked
    startup, lost data, or a service to restore;
  - where something is found in the product, or how a person reaches it, unless the input
    or the Project context says so;
  - turning text the change quotes from another project (a dependency's release notes or
    changelog) into a change or an action of this one, unless the change's own words
    apply it;
  - writing about what the evidence lacks: a field the input says nothing about is empty.
- **`what_changed` is one sentence.** It is the bold line of every template that prints
  `whatChanged`, so it has to read as one.
- **A dependency update reaches the AI without what it quotes.** The first replays showed
  that the prompt rule alone does not stop a Spring Boot patch bump from getting the Gradle
  step its quoted release notes describe, once as a step "if it applies to you" and once
  as a breaking change.
  - A change is a dependency update when its author is `dependabot[bot]` or
    `renovate[bot]`, or its head branch starts with `dependabot/` or `renovate/`. A GitLab
    merge event names whoever merged, not the author, so the branch is what recognizes a
    Renovate merge request there. The head branch of a GitHub pull request or a GitLab merge
    request, delivered or imported, is therefore recorded on the change (`head_branch`,
    Flyway `V31`); [#19](https://github.com/hoangluongtran0309/ReleaseFlow/issues/19)
    builds on it to find issue keys.
  - For such a change, the description the AI receives drops `<details>` and
    `<blockquote>` elements, Markdown blockquotes, and the sections headed "Release notes",
    "Changelog", or "Commits". The change's own lines, what is bumped and from which version
    to which, stay. The change keeps its description as delivered; only the AI's copy is
    trimmed.
  - The user message says `dependency_update: true`, and only then does the prompt add
    that this change is breaking only when its own words say so, and has a migration step
    only when its own words ask for one. Sent with every change, that sentence was read as
    a rule for all of them: in all three replays the AI stopped marking dbvault-cli !5
    breaking, though it made the CLI drop the unversioned API paths and require a 0.3
    server. The system prompt is therefore built per request, and every other change
    gets `dependency_update: false` and no such rule.
  - The first of the breaking rules, for every change, stays "if you are unsure whether
    the change is breaking, set `breaking_change` and `needs_human_review` to true"; the
    dependency rule, when sent, comes after it.

### What the AI returns

- `neutral_core` gains two fields:
  - **`migration_kind`**, one of:
    - `none`: nothing to do, and `migration_step` is empty;
    - `required`: existing installations stop working, or lose a protection, until the
      step is done, as when a change says that a renamed setting's old name is no longer
      read;
    - `conditional`: only some installations need it, and the step names the condition;
    - `recommended`: advisable, but nothing breaks without it.

    A step is `required` only when the evidence says so. A kind that does not match the
    step is normalized rather than rejected: with one request per change and no automatic
    retry ([ADR-0009](0009-automatic-ai-classification.md)), a rejected answer would cost
    the category, the summary, and every narrative. `none` with a step becomes
    `recommended`, and any other kind without a step becomes `none`. Either correction
    adds a `MIGRATION_KIND_MISMATCH` review trigger, whose detail is the kind the AI
    returned, so a person checks the step. A step whose kind is missing reads as
    `unspecified`, since nothing says how much it asks, and adds the same trigger; a
    step with an unknown kind becomes `recommended`. A missing kind with no step is
    simply `none`, since there is nothing to check.

    A step that only says nothing needs doing — "No immediate action is required", "No
    migration required", "Nothing to do" — is no step, so the parser drops it before the
    kind is read, and the kind becomes `none`. Read as a step, `none` would become
    `recommended`, the wrong direction. A fact written beside that verdict, such as that
    existing passwords move to the new key when edited, belongs in `limitations`, where
    the replays already put it. A step is kept when the verdict is qualified ("unless",
    "if", "for most installations"), follows something to do ("no further action"), or
    sits beside a clause that still asks something ("must", "should", or an imperative
    such as "Rename"). A kind other than `none` for a dropped step is corrected like any
    kind for no step.
  - **`limitations`**: only what the change's own text says it deliberately does not do
    yet, such as "certificate validation is enforced only for MongoDB", or that existing
    passwords keep the old scheme until each target is next saved. That is a fact the
    note states, not a step: the evidence asks nobody to re-save anything. Otherwise it is
    empty, and an answer that leaves it out reads as empty too.

    The replays still returned remarks about the input as limitations, so the parser
    drops, deterministically, every sentence of an AI's limitations that talks about the
    input rather than the change: "not provided", "not specified", "not detailed", "no
    information", "no mention of", "does not mention", and their kin in English and
    Vietnamese. It drops, the same way, every sentence that only states the change's
    scope: "does not affect…", "has no impact on…", "only affects the CI environment",
    "only the tests were changed", "is unchanged". Scope is what an audience's relevance
    decides (below), not something the change does not do yet. A sentence that names
    where a real limitation applies, such as "certificate validation is enforced only for
    MongoDB", is kept. A person's limitations are kept as written.

    Both filters work on the answer alone: the prompt and everything else sent to the
    provider are unchanged, so recorded replays of the request stay valid.
- **Summaries recorded before this decision have a fifth kind, `unspecified`**, when
  they have a migration step, and no limitations. Their steps were written as "what to do
  when upgrading" and some say "no direct action is required", so reading them as
  `required` would print that sentence under a required label. An `unspecified` step is
  rendered with the neutral label templates used before, and is never treated as
  required, conditional, or recommended. The AI never returns it; an answer whose step
  has no kind is read as one (above).
- Both fields are part of the neutral summary everywhere it goes: Edit summary,
  translation, and templates, which get `limitations`, `migrationKind`, and the sections
  `migrationRequired`, `migrationConditional`, `migrationRecommended`, and
  `migrationUnspecified`. Edit summary offers all five kinds. A request that names no
  kind, as API callers written before this decision send, records `unspecified` for a
  step and `none` without one.

### A change that cannot stand on its title

- A change whose title, after the Conventional Commit prefix and issue keys are removed,
  has fewer than three words needs a summary a person wrote, unless its description gave
  the AI something to work from. An AI summary is enough only when the description has at
  least ten words, not counting HTML comments such as a pull request template's hints,
  and the AI did not find the context insufficient. Otherwise the AI can only restate the
  title: the replays turned "fix", with no description, into "A fix was made in the
  codebase." With no summary at all, the title is all the note has.
- Approval answers `409 change_summary_required` and names those changes. The release page
  marks each one and links its Edit summary. Once a person writes the summary, approval
  goes ahead.
- The check is deterministic and never calls AI. A review decision is not enough to
  clear it, because a decision records a judgement, not the words a reader will see.

### A fixed temperature

- No classification request set a temperature, so every provider used its default of
  1.0, and the same change came back with different answers: one replayed change's
  migration kind was `recommended` once and `none` twice. Every provider is now asked at
  temperature `0`, the lowest each accepts, and the value is fixed rather than
  configurable.
- The trade-off: it narrows the variance but does not remove it, since none of the three
  providers guarantees the same answer twice even at `0`, so the replay still scores
  several samples. What is lost is variety of wording, which a summary of evidence does
  not need. A model that accepts no temperature but its default, as OpenAI's reasoning
  models do, refuses every request; each one then becomes a `CLASSIFIER_FALLBACK`, so such
  a model cannot be used for classification.

### A narrative per audience

- **A narrative becomes `{relevance, headline, body}`:**
  - `relevance` is `none` (this reader would neither notice nor need the change),
    `brief`, or `full`;
  - `headline` is that audience's bold line: one line, at most 20 words, without links;
  - `body` is what `narrative` was.
- The response schema requires one such object per audience code. A malformed narrative
  never makes the whole answer unusable ([ADR-0011](0011-audience-release-notes.md)):
  an unknown relevance reads as `full`, a headline over 20 words or over several lines is
  dropped, and a plain string, as answers were before, is a full body.
- **An empty narrative is left out only when it says nothing.** A narrative with neither
  headline nor body is left out when its relevance is `full`, since it then renders
  exactly as having no narrative. `none` with no text is the natural answer for an
  audience a change does not concern, and leaving it out would include the change, so it
  is kept; so is `brief` with no text, which still hides detail lines. Edit summary
  applies the same rule.
- **The filters of the neutral summary apply to the narratives.** A headline that remarks
  on missing evidence ("not detailed", "not provided", "not specified") is dropped, and so
  is each such sentence of a body, as for limitations. The scope filter does not apply:
  telling a reader a change does not affect them is a narrative's job.
- `audience_narratives` stores the objects. A new migration rewrites each stored string
  as `{relevance: full, headline: "", body: <string>}`, so the code reads one shape and
  those changes render as they did.
- **The digest selects per audience.** It leaves out a change whose relevance for the
  audience is `none`, unless the change is breaking: a breaking change is in every note,
  and `none` on it reads as `brief`. A change with no narrative for the audience (no AI,
  a failure, an audience added later) is included, as it is now. Counts and the breaking
  warning are computed for each audience from what its note shows.
- An audience left with nothing gets a note all the same: title, release summary, and one
  line saying that nothing in the release concerns it. Approval still writes one note per
  audience and language, and publication still needs every note.
- **An automation action delivers such a note as it is.** Each action already names one
  audience, chosen by an administrator, and the note says plainly that nothing concerns
  that audience. Skipping it would need an outcome that is neither success nor failure,
  and a rule for whether it stops the actions behind it
  ([ADR-0020](0020-automation-rules-and-runs.md)); no option is added for it.
  (Amended on 2026-11-19: such an action is skipped, unless a person wrote the note; see
  the end.)
- Templates gain:
  - `headline`, the audience's headline, or `whatChanged` when it has none, so it always
    has a value;
  - `relevance`, `brief` or `full`;
  - `brief`, a section that is true for a brief change.

  `{{narrative}}` keeps meaning the body. Templates that print `whatChanged` keep doing
  so; resetting a preset adopts the new one.
- The presets use `**{{headline}}**`, keep their detail lines inside `{{^brief}}`, and
  print a required migration step whatever the relevance.
- Headline and body are translated like the other texts of a change, as `headline.<code>`
  and `narrative.<code>`. A relevance is not text and is never translated.
- **Edit summary** shows a relevance, a headline, and a body for each audience. The API
  accepts either an object or a plain string, which means `full` with no headline. A
  relevance a person chose stands like the rest of a person-written summary: the AI never
  replaces it.
- **Presets.** Each preset intent ends by saying when a change is `none` for it: for end
  users, build, CI, dependency, test, and internal changes they cannot see. The operator
  intent no longer asks for "what to watch after deploy": asked for in general, the AI
  advised watching for new dependency pull requests on a change that pins base images.
  It names something to watch only when the change or the Project context does. A fourth
  preset, `support`, joins the ones registration seeds. It covers what customers may ask
  about, what to tell them, and whether a step is required or only advisable.
  Organizations that existed before can add an audience coded `support` and reset it to
  the preset; V13 is not changed.
- The release summary stays one text for every audience. A headline line per audience
  needs the whole release in view and belongs to
  [#23](https://github.com/hoangluongtran0309/ReleaseFlow/issues/23).

## Consequences

- Each change still costs exactly one AI request. The answer is longer: two summary
  fields, and three fields instead of one per audience.
- The Project context leaves the system for the AI provider and DeepL, as pull request
  text already does when they are configured.
- Notes of changes classified before this decision render as they did. Changes
  classified afterwards can leave some audiences' notes, even in templates nobody reset.
- A release whose changes have short titles and no summary cannot be approved until a
  person writes them. Without AI this is the only new step, and it applies only to those
  titles.
- A note can list no change at all, and every delivery that sends notes must accept one.
  (Amended on 2026-11-19: an action skips such a note unless a person wrote it; see the
  end.)
- A malformed migration kind costs a review, never the answer.
- A dependency update's quoted release notes never reach the AI, whatever they say;
  something they announce that does affect the project has to be in the change's own words,
  or added by a person.
- A short-titled change with an AI summary can still wait for a person when its
  description was empty or thin.
- An operator who chose an OpenAI reasoning model for classification has to choose another
  one.
- The PR is checked against the dbvault regression fixtures (render and full replay)
  before it is merged; [#18](https://github.com/hoangluongtran0309/ReleaseFlow/issues/18)
  brings that into CI.

## Amendment, 2026-11-19: an action whose note has nothing for its audience

- Status: Accepted
- Tracked by: [#108](https://github.com/hoangluongtran0309/ReleaseFlow/issues/108)
- Amends with it: [ADR-0044](0044-retire-an-audience.md#amendment-2026-11-19-a-second-reason-to-skip),
  whose `SKIPPED` gains a second reason

The decision above stands, except that an automation action no longer delivers a note
that nothing in the release concerns. The note itself is written, translated, approved,
and published as before.

**What was found.** In dbvault acceptance finding 36, on 1.3.0-rc.1, both changes of
dbvault v1.4.1 were `none` for the dba and End user audiences, so their notes held the
title, the release summary, and the line "Nothing in this release concerns this
audience". Rule R1 delivered them as they were, as this decision said it would. The
public changelog now has two entries, End user in English and in Vietnamese, that say
only that, and lists them as "v1.4.1 Written for End user". A public changelog entry is
never edited or removed. Confluence got a page for dba and the Zendesk stand-in an
article for End user in Vietnamese, both with the same line.

The reason given above for delivering it no longer holds. It was that skipping "would
need an outcome that is neither success nor failure, and a rule for whether it stops the
actions behind it". [ADR-0044](0044-retire-an-audience.md) added that outcome: `SKIPPED`
is terminal, stops nothing, records no delivery metric, and a run whose actions all
succeeded or were skipped succeeds.

**Decision.**

- **Such an action is skipped.** An action whose note has nothing for its audience ends
  `SKIPPED` with the reason `nothing_for_audience`. It calls no provider, so no public
  changelog entry, page, article, or message is written.
- **It is decided when the action runs**, as the retired-audience check is: when the
  worker claims the action, before any call. It is not decided when the rule is enabled
  or when the run is created, so nothing stored on a rule or a run says it, and nothing
  needs a migration.
- **It is decided from the release's changes, never from the note's text.** The worker
  takes the changes the release includes and asks `ReleaseNoteDigest.concerns`, the
  function the digest uses to choose a note's changes, whether any of them concerns the
  action's audience. The note's line is written when the digest finds none, so the skip
  and the line come from the same function and the same rule: a breaking change concerns
  every audience, a security change concerns operators, contributors, and support, a
  change with no narrative for the audience concerns it, and any other change unless its
  relevance is `none`. The line is never matched, in any language.
- **A note a person wrote is delivered as written.** When the release's note for the
  action's audience and language no longer follows its template (`auto_rerender` is
  false), the changes are not asked: a person's edit is theirs, whatever the changes say,
  and ReleaseFlow does not second-guess it. That is also the way to deliver such a note on
  purpose: before publication, a person edits it. No option is added to rules.
- **Every trigger skips the same way**: a publication, a person's run, a cron schedule, a
  reminder before a planned release, and a signed call. A reminder's release is approved
  rather than published, so its note and its changes can still change; the skip reads
  them as they are when the action runs, as for any other trigger.
- **The rest is ADR-0044's `SKIPPED`**: the actions behind it run, the run page shows the
  reason in both interface languages, no delivery metric is recorded, a skipped action is
  not retried, and a run whose actions all succeeded or were skipped succeeds, with
  nothing delivered when every action was skipped. The order of the checks, and what the
  API says, are in [ADR-0044's amendment](0044-retire-an-audience.md#amendment-2026-11-19-a-second-reason-to-skip).
- **With every audience concerned, every run is what it is today.** No note's text
  changes, so the golden package and the dbvault notes are unaffected.

**A known limit: the changes are read as they are when the action runs.** A published
release's changes are fixed, and so are its notes, and a person's summary edit is refused
once the release is published. A change can still come to concern an audience, or stop,
in two ways: a recorded review from the Change Inbox sets or clears its breaking and
security flags, and the AI can be asked for the narratives it lacks (ADR-0044). The skip
follows the change as it is then; the published note keeps what it was written from. So
the two can disagree, in two ways:

- A change that did not concern the audience and later does: the note still says nothing
  concerns the audience, and the action delivers it, as every action did before this
  amendment.
- A change that concerned the audience and later does not, such as a breaking change that
  is `none` for it and whose breaking flag a review clears: the note lists it, and the
  action skips it. The note is not delivered by that rule, though it has something to say.

Neither happens unless a change of a published release is reviewed again or given a
narrative, and a rule is then run for it again, by hand, on a schedule, or by a signed
call. Deciding from what the
note was written from would need it stored with the note, which is a migration, or the
note's text matched, which this decision refuses. The second case is tested and written
in `docs/automation.md`, so a person who meets it knows why.

**Corrections are #87's to decide.** [ADR-0046](0046-correcting-a-published-note.md)
lets a published note gain revisions and adds a `CORRECTION` run. Its slice
([#87](https://github.com/hoangluongtran0309/ReleaseFlow/issues/87)) must decide how this
skip holds for a corrected note, and this amendment does not decide it for it. At least:

- whether a revision written by hand counts as a note a person wrote, and is therefore
  delivered as written;
- whether a revision rendered again, from today's changes, is skipped by those same
  changes, and so closes the known limit above for that note;
- whether a correction run skips with `nothing_for_audience`, and what it offers for an
  action that was skipped before: ADR-0046 offers only an action with a `SUCCEEDED` run.

(Decided on 2026-11-20 by [ADR-0046's amendment](0046-correcting-a-published-note.md#amendment-2026-11-20-rendering-again-what-it-changes-in-dbvault-and-the-skip):
a `MANUAL` revision is a note a person wrote; a rendered revision is skipped by the changes
it was rendered from; a correction run never skips for nothing to say, and offers no action
that was only ever skipped.)

**Consequences.**

- A rule like R1 no longer adds a permanent public changelog entry, a page, an article,
  or a message that only says nothing concerns its reader, and the actions behind it
  still deliver.
- A note that nothing concerns is still written, approved, readable on the release page,
  and downloadable. Only its delivery is skipped.
- An administrator learns of a skip only on the run page, after it happened. Saying
  before publication which actions would be skipped, on the release page and in the
  release API, is new functionality, left to
  [#109](https://github.com/hoangluongtran0309/ReleaseFlow/issues/109) for 1.4.0.
- The two entries already on the lab's public changelog stay. They are immutable, and #87
  corrects an entry but never removes one.
- A replay that checks run outcomes sees v1.4.1's dba and End user actions as `SKIPPED`.
  What the dbvault fixtures expect is decided in the dbvault workspace.
- The tests: a run for a release whose note has nothing for its audience, whose action
  ends `SKIPPED` with `nothing_for_audience`, calls no provider, writes no public
  changelog entry, and records no delivery metric, while the action behind it runs and
  the run succeeds; the same for a person's run and a scheduled one; a note a person
  edited, delivered as written though no change concerns its audience; a breaking change
  and a security change that are `none` for the audience, delivered; a change with no
  narrative, delivered; and a breaking change that is `none` for the audience and whose
  breaking flag a review clears after publication, skipped, for the known limit.

## Amendment, 2026-12-23: a narrative's closing sentence that only says nothing needs doing

- Status: Accepted
- Tracked by: [#113](https://github.com/hoangluongtran0309/ReleaseFlow/issues/113), which
  stays open for the rest of its request

The decision above stands, except that an AI narrative no longer keeps a closing sentence
that only says nothing needs doing. The request does not change.

**What was found.** dbvault v1.4.0's English notes end narratives with sentences that tell
the reader nothing, and none of the filters above matches them (dbvault acceptance
finding 32): "No changes are needed in your code." (PR 73, Contributor), "No changes are
needed unless you want to use or test the new parameter." (PR 74, Contributor), "No action is
required unless you want to use this feature in your scripts." (PR 74, dba), and "No
configuration or operational changes are required." (dbvault-cli MR 15, Operator). The
decision above says that telling a reader a change does not affect them is a narrative's job,
so this amendment draws the line: a narrative still says what a change means for its reader,
and only a closing verdict with nothing else in it is left out.

**Decision.**

- **Only the closing sentence, and never the only one.** The filter reads the last sentence of
  an AI narrative's body, after any list marker (`-`, `*`, `+`, `•`, `1.`, `1)`), and only
  when the body has at least two sentences. A headline, the neutral summary, and anything a
  person wrote are never filtered.
- **Only a verdict with nothing else in it.** The whole sentence must be a verdict that
  nothing needs doing ("No operational changes are required.", "No action is needed from
  users.", "Không cần thao tác gì thêm."), with at most whom or where it concerns and a
  condition every new feature meets ("unless you want to use this feature"). A colon or a
  semicolon followed by more, a comma, "but", "because", or any other condition keeps it.
  When unsure, the sentence stays.
- **When, or by whose hand, is information.** A verdict that says "manual", "manually",
  "immediate", "immediately", or "at this stage", or "thủ công", "ngay", "lập tức", "tức
  thì", "giai đoạn này", or "lúc này", is kept: "No manual migration is needed." tells an
  operator something "No migration is needed." does not.
- **What changed is not filler.** "No product behavior has changed." describes the change and
  stays.
- **Limitations are not filtered.** A limitation that restates the narrative stays, as
  [decided on 2027-01-02](#amendment-2026-12-31-the-passage-a-narrative-rests-on).
- **Nothing is filtered on a breaking change or one with a migration step** (a migration kind
  other than `none`): there, a sentence about what readers need to do is never left to a
  pattern.
- **It is applied where the AI's narratives are stored**: when a change is classified, and
  when the AI writes the narratives a change lacks
  ([ADR-0044](0044-retire-an-audience.md)). Narratives stored before this amendment are not
  rewritten; a release approved after it writes its notes from them as they are.
- **The sentence is kept for reviewers.** It is stored beside the narrative it was left out
  of, as `leftOut`, with no migration: a narrative with nothing left out is stored exactly as
  before. The change page shows it under the narrative, as "Left out of the note:" and "Đã bỏ
  khỏi note:" in the interface language, with the sentence as the AI wrote it, and the
  changes API gives it as `audienceNarrativeDetails.<code>.leftOut`, only when set. A person
  who wants it back writes it with **Edit summary**, which rebuilds each active audience's
  narrative and so clears the field; a retired audience's narrative is kept as it was.
- **It is never sent and never published.** The sentence is never sent to the AI (a request
  for missing narratives is built from the change's evidence, never from stored narratives)
  or to DeepL (a note's texts are each narrative's headline and body), and no note, revision,
  public changelog entry, feed, or Action delivery carries it.

**How it was measured.** The rule was measured on gpt-4.1's answers: the recorded answers
of rf-regression's replays and fixtures and the golden package's inputs, 3,410 distinct
narrative bodies. Before the "manual", "immediate", and "at this stage" rule it left out 116
distinct sentences from 315 bodies; that rule keeps 14 of them (21 bodies), such as "No
manual migration is needed." and "No immediate action is required from contributors.", so
it leaves out 102 distinct sentences from 294 bodies. No sentence was the body's only one,
and the guard kept one. The Java rule leaves out exactly the same sentences as the scan. A
model words its verdicts its own way, so the rule needs measuring again on another model
before that model is relied on. It was measured on gpt-6-luna on 2027-01-02, on three answers
for each of dbvault's 101 changes: none of their 934 narratives ended in a sentence that only
says nothing needs doing, so the rule had nothing to leave out.

**Consequences.**

- Notes written from narratives classified after this amendment lose the four v1.4.0
  sentences above, and their translations lose them with them; "No product behavior has
  changed." stays.
- A reviewer sees every sentence that was left out, beside the narrative, and can put it
  back by hand.
- A verdict worded another way, or by another model, stays in the note; the filter only ever
  removes what it is sure of.
- rf-regression's recordings and the golden package's snapshots do not change: they hold
  narratives as stored, and the filter applies when a change is classified or given missing
  narratives.

## Amendment, 2026-12-25: a change that stops a working setup until someone acts is breaking

- Status: Accepted
- Tracked by: [#246](https://github.com/hoangluongtran0309/ReleaseFlow/issues/246)

The decision above stands. This amendment writes down what "breaking" means, so that people and
the AI use one definition. No request changes.

**What was found.** A CLI stops sending the password over plain HTTP to a remote server unless
the user sets an opt-out. Local addresses are unaffected. Its description says "secure by
default, with a visible opt-out", not "breaking", and reviewers approved it as a security fix
that is not breaking. gpt-4.1 said not breaking in its one answer. gpt-6-luna said breaking in
three answers of three, each with a conditional step.

**Decision.**

- **A change is breaking when a supported setup that worked stops working after the upgrade
  until someone acts.** It is breaking even when only some setups are affected, and even when
  its own description doesn't say so.
- **An opt-out doesn't make a change compatible.** It makes the fix easy, but someone still has
  to set it.
- **Breaking and the migration kind answer different questions.** Breaking says that a working
  setup stops. The kind says who has to act. The case above is breaking, and its step is
  `conditional`.
- **The prompt doesn't change.** It already says that a change is breaking when it "removes or
  incompatibly alters behavior, configuration, or APIs that users rely on", and to set the flag
  when unsure. A dependency update keeps its own rule in the prompt.
- **A reviewer still decides.** A recorded review may set or clear the flag, as before.

**Options not chosen.**

- **Breaking only when the change's own words say so.** This needs a prompt change. When a
  similar sentence, meant for dependency updates, was sent with every change, the AI stopped
  marking a CLI change that dropped the old API paths as breaking (see
  [What the AI is told](#what-the-ai-is-told)).
- **No fixed definition**, with reviewers deciding each time.

**Consequences.**

- Such a change is listed under breaking changes, is in every audience's note, always needs
  review, and keeps a closing sentence that says nothing needs doing.
- The rules can't recognize it: they read a `!`, a label, or a footer. Without AI, a person
  marks it.
- Changes already classified or reviewed stay as they are.
- Every recorded answer stays valid.

## Amendment, 2026-12-25: a step is printed whatever the relevance

- Status: Accepted
- Tracked by: [#239](https://github.com/hoangluongtran0309/ReleaseFlow/issues/239)

The decision above stands, except that the presets no longer hide a migration step from an
audience that reads a change as `brief`, and the end-user preset prints a conditional step.

**What was found.** The presets printed a required step whatever the relevance, and kept the
others inside `{{^brief}}`. On one release the AI read a change with a conditional step as `brief`
for operators and database administrators. Their notes kept a vague hint and lost both the
condition and the action. The kind also depends on the model: on the same twelve changes,
gpt-4.1 called 6 steps of 13 required, and gpt-6-luna none of 10. So whether an operator saw a
step came to depend on the relevance the AI chose.

**Decision.**

- **The operator, contributor, and support presets print every step whatever the relevance**,
  each under its own label, a step with no recorded kind included. `brief` still hides why,
  detail, and limitations.
- **The end-user preset prints a required and a conditional step**, whatever the relevance. When
  a client stops working until its user sets an option, the step is conditional and the end user
  is the one who needs it. It still prints neither a recommended step nor one with no recorded
  kind.
- **A new audience starts from a template that prints every kind of step.** The Audiences page
  used to offer one that led with `{{whatChanged}}` and printed no step at all. It now leads with
  `{{headline}}` and labels the four kinds as the presets do, in the Organization's output
  language. Audiences added earlier keep what they have.
- **The prompt doesn't change.** Telling the AI that `brief` loses a step would change every
  request and still depend on the model.
- **`V48` replaces the presets' templates nobody changed.** A preset's template, in any language,
  is replaced only when it is exactly the text shipped from 1.1.0 to 1.5.1. A template that
  differs at all, one from 1.0.x, and a custom audience's, even one identical to a shipped
  template, are never rewritten. A retired preset's is replaced like any other. Names, intents,
  and footers don't change.

**This is the first migration that replaces template text somebody may have read.** `V34` only
filled a footer column it had just added, so there was nothing to lose. `V48` can't tell a
template nobody opened from one an administrator read and chose to keep. It is accepted because
the old text loses a step without saying so, only an exact match changes, the change is in the
upgrade notes, and writing the old text back undoes it. It is not a precedent for rewriting text a
person edited.

**Options not chosen.**

- **Leaving existing presets until someone resets them.** Every Organization would keep losing
  steps until an administrator read the release notes, and a reset also overwrites the name, the
  intent, and the footer.
- **Rewriting custom or edited templates**, by moving the step sections out of `{{^brief}}`. That
  changes words a person wrote. The guide shows which lines to move.

**Consequences.**

- A full change reads as before in the operator, contributor, and support notes.
- A breaking change that is `none` for an audience reads as `brief`, so its step is now in every
  preset's note unless the end-user one leaves out its kind. End users can meet a step meant for
  operators, under "If it applies to you".
- An approved note keeps the template it was approved with. A published note, and the same note
  rendered again, keep theirs too, so only a correction written by hand can add a step to one.
- No AI or DeepL request changes: a step was already translated whatever the template printed.
- An administrator with an edited or a custom template moves the lines by hand.
- A custom audience's template for a language added later is still a copy of its main one, so the
  step labels have to be translated there.

## Amendment, 2026-12-25: a change the AI could not summarize

- Status: Accepted
- Tracked by: [#245](https://github.com/hoangluongtran0309/ReleaseFlow/issues/245)

[ADR-0013's amendment of the same day](0013-context-sufficiency-and-duplicates.md#amendment-2026-12-25-an-answer-that-cannot-say-what-changed)
records an answer whose `what_changed` is empty as succeeded when the context is insufficient, and
takes only its context score and reasons.

**Decision.**

- **No relevance is taken from such an answer.** In the measured answers it was `none` for every
  audience, which would leave the change out of every note once a reviewer cleared or never set the
  breaking flag. The change has no narrative instead, so it is in every audience's note.
- **It reads as after a failure**: under its title, or under the summary a person writes. A title
  of fewer than three words still waits for a person's summary before approval.
- **The prompt and the response schema don't change.** `what_changed` stays a required field that
  may be an empty string.

## Amendment, 2026-12-31: the passage a narrative rests on

- Status: Accepted
- Tracked by: [#111](https://github.com/hoangluongtran0309/ReleaseFlow/issues/111)

**What was found.** In dbvault v1.4.0, a narrative said that recent backups load faster in the
console, though the change only added a parameter to the API. Another said that a label makes it
clear a job ran successfully, though a failed job shows the same label. Nothing pointed at either.

**Decision.** The AI quotes, for each narrative, the passage of the change it rests on.

- **The one passage, of at most 30 words, that best supports the headline**, copied character by
  character from the change, its linked issues, or the Project's context, in the language of its source. The rule about the output
  language says so too, so that it is never translated. It is empty when the relevance is `none`.
  The response schema requires the field, `evidence`, for every audience, before the headline and
  the body, so the AI quotes before it writes.
- **ReleaseFlow looks for the passage in what was sent**: the title, labels, target branch, and
  description of the change, the fields of its linked issues, and the Project's context, each on its
  own and cut where the request cut it. A dependency update is searched without what it quotes from
  upstream, which was not sent.
- **A true quotation is found whatever its marks.** White space, letter case, Markdown marks, a
  link's address, the shape of quotation marks, dashes, and ellipses, and punctuation at either end
  make no difference. Any other difference does, and a passage starts and ends with whole words.
- **A longer passage that is there still counts.** Only its first 30 words are kept. One of more than
  4,000 characters, the most a description is sent with, is refused without being looked for.
- **A narrative with words and no valid passage adds one trigger**, `NARRATIVE_EVIDENCE_MISSING`,
  whose detail lists the audience codes, in the order of their codes. Like every trigger, it only
  adds a need for review: the narrative, the category, and the flags stay as they were. A `none`,
  or a narrative with no words left, needs no passage.
- **The passage belongs to the AI's words.** It is stored beside the narrative, as `leftOut` is,
  with no migration: absent when there is nothing to say, empty when the AI quoted nothing that is
  there. **Edit summary** keeps it only beside a narrative whose relevance, headline, and body the
  person left as they were. What a person writes never has one, and a request that sends one is
  ignored.
- **A narrative recorded before this has none.** Nothing is said about it, and it adds no trigger.
  Neither do the narratives of an answer whose words aren't kept because a person wrote the summary.
- **Reviewers see it, and nobody else.** The change page and the Review tab show it under the
  narrative, and the changes API gives it as `audienceNarrativeDetails.<code>.evidence`. It never
  reaches a note, a revision, DeepL, a later AI request, a public page, or an Action.

**What the pilot found.** On 2027-01-01, gpt-6-luna answered the first wording of this prompt for
twelve changes of dbvault, three times each. A person read all 36 answers.

- No answer was cut off, refused, or without its evidence, and no fact was one its source doesn't
  support. Luna says far less often than gpt-4.1 that nothing needs doing. So the design above stands.
- **The relevance was not stable.** In 16 of 52 cases, one audience of one change, the three answers
  disagree, and 3 of them jump between `full` and `none`. dbvault #27 changes only documentation, which
  the operators' intent calls `none`. Two answers said `full`.
- **A passage could be true and support little**: "Only `true` counts." under the headline "Remote HTTP
  CLI settings need HTTPS or an explicit opt-out".
- **10 of 120 headlines ended in a period.**
- **Some narratives remarked on the change instead of describing it**: "No migration step is
  specified.", "No action is described.", "Review the change before release."
- **A name that the change writes in code was written in code in 50 of 93 places.** gpt-4.1 did so in
  none.

**Five changes to the prompt**, before the other changes are recorded:

- **The relevance is decided in an order.** First `none`, when the audience's intent says that a change
  like this is none, or the reader would neither notice nor need it. Then `full`, when the reader has to
  act or needs detail the headline can't hold. `brief` is every other case.
- **The passage is the one that best supports the headline**, as the decision above now says.
- **A headline has no final period**, and still no link.
- **A narrative never says that nothing needs to be done, that no step is given, or that somebody
  should review the change**, unless the change's own text says so. No filter was added for these
  sentences at first: what the new wording leaves was counted, as below.
- **A name that the evidence writes in code stays in code** in the neutral summary, the headline, and the
  body ([#113](https://github.com/hoangluongtran0309/ReleaseFlow/issues/113)). The prompt asks for it and
  ReleaseFlow doesn't check it. DeepL's answer already gets its source's code spans back
  ([ADR-0040](0040-translation-placeholders.md)).

The pilot's answers belong to the first wording, so its twelve changes were asked again with the others.

**What the round found.** gpt-6-luna then answered all 101 changes three times with the prompt as
revised.

- None of the 303 answers was cut off, late, or unusable.
- Of 924 narratives, one has no evidence, and no headline ends in a period.
- 711 of 735 technical names are in code.
- In 116 of 417 cases, one audience of one change, the three answers don't agree on the relevance.
- 12 narratives still remark that no step is given.
- The security flag is set on ordinary features, and four answers call a new feature breaking because of
  its own limits.
  [ADR-0037's amendment](0037-security-changes-and-release-note-structure.md#amendment-2027-01-02-both-flags-are-judged-by-what-existed-before-the-change)
  changes the prompt for both.

**What the final round found.** On 2027-01-02, gpt-6-luna answered all 101 changes three times again,
with the prompt as 1.6.0 sends it. The prompt stays as it is.

- None of the 303 answers was cut off, late, or unusable.
- Of 934 narratives, one has no evidence, and no headline ends in a period.
- 791 of 817 technical names are in code. 24 of the other 26 are numbers, such as `400`.
- In 115 of 417 cases the three answers don't agree on the relevance, and 116 in the round before. The
  prompt didn't make the relevance more stable.
- **More relevances are `full`:** 493 `full`, 441 `brief`, and 317 `none`, against 448, 476, and 327 in
  the round before. gpt-4.1 had 570, 431, and 250. This is accepted.
- 61 answers ask for a review, and 84 did before.
- 11 narratives say that no step is given or needed. The filter below leaves out 8 of those.
- What it did to both flags is in
  [ADR-0037's amendment](0037-security-changes-and-release-note-structure.md#amendment-2027-01-02-both-flags-are-judged-by-what-existed-before-the-change).

**A remark that no step is given is left out** (2027-01-02,
[#113](https://github.com/hoangluongtran0309/ReleaseFlow/issues/113)).

- **It is a remark about the input**, like "Rollback steps are not provided.", and is treated as one: in
  limitations, headlines, and bodies, in English and Vietnamese, and never in a person's words.
- **Only the remark goes.** "Deleting old artifacts is logged, and no migration step is specified."
  becomes "Deleting old artifacts is logged." A sentence is read clause by clause, split at a semicolon
  or at a comma before "and" or "but".
- **The whole clause has to be the remark.** "It makes no changes to backups." and "If no backups would
  be deleted, the command says so in one line." stay. So does a sentence whose remaining words start
  with what may be a name in lower case.
- **A clause that only names the subject goes with it**: "This change describes console behavior; it does
  not describe a deployment or configuration change."
- **A migration step that only says so is no step.** "No migration step is specified." was read as a step
  before, so a change whose kind was `none` became `recommended`. A step that says anything more keeps
  all its words.
- **The request doesn't change.** The filter reads the answer, so it can be measured on the 303 recorded
  ones.

**A limitation that a narrative repeats stays** (2027-01-02, #113). The end-user note prints no
limitations, so its reader finds the limitation only in the narrative. In the other notes, someone who
skims finds it on its own line. Leaving out either one would take it from one of these readers.

**What it can't do.** The trigger can't catch a wrong conclusion beside a right quotation. Both
narratives above could quote their change and pass. The passage under the narrative makes that
visible to a reviewer, who still decides. No rule of ReleaseFlow judges whether a claim follows from
its passage.

**Consequences.**

- Every classification request changes, for every provider, and so every recorded answer is recorded
  again. That happens once, with the amendment below,
  [ADR-0013's](0013-context-sufficiency-and-duplicates.md#amendment-2026-12-31-the-ai-is-told-what-to-answer-without-evidence),
  and
  [ADR-0049's](0049-terms-translated-more-than-one-way.md#amendment-2026-12-31-classification-has-the-same-output-limit).
- An answer is longer by one passage per audience.
- A model that rewords what it quotes sends more changes to review. How often is measured on the
  recorded answers before a model is relied on.

## Amendment, 2026-12-31: a change with too little evidence stays in every note

- Status: Accepted
- Tracked by: [#245](https://github.com/hoangluongtran0309/ReleaseFlow/issues/245)

[ADR-0013's amendment of the same day](0013-context-sufficiency-and-duplicates.md#amendment-2026-12-31-the-ai-is-told-what-to-answer-without-evidence)
has the AI restate the title of a change that says nothing more. Its answer is then kept whole,
relevances included. gpt-6-luna answered `none` for every audience for such a change, which would
leave it out of every note.

**Decision.**

- **`none` needs evidence.** The prompt asks for `none` when the evidence shows that an audience is
  not concerned. When it is too thin to tell, it asks for `brief`, with a headline that restates the
  change, and never `none`. The order the amendment above gives the three relevances doesn't change this.
- **Too little evidence is not a breaking change.** When a change says nothing at all about what it
  does, that alone leaves `breaking_change` false, and the change needs review. "If you are unsure
  whether the change is breaking" stays the first of the breaking rules, for every other doubt.
- **ReleaseFlow doesn't correct a relevance.** A `none` the AI still answers is kept, as before.

**Consequences.**

- **More changes may reach more notes.** A small maintenance change that was `none` may become
  `brief`. The recording round counts each audience that goes from `none` to `brief` against the
  recorded gpt-4.1 answers and lists those changes, before the new answers are adopted.
- A title of fewer than three words still waits for a person's summary before approval.
