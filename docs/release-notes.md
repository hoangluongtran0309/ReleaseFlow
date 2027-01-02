# Release notes

A release collects reviewed changes. When it is approved, ReleaseFlow writes one note
for every audience in every release note language; when it is published, those notes
are frozen, and an administrator corrects one only by adding a revision.

## Audiences

Every approved release gets one release note per **audience**. Administrators
manage audiences on the **Audiences** page or through `/api/audiences`. Each
Organization starts with four presets, named in its output language
(English or Vietnamese):

| Code | Writes for | Template | Footer |
| --- | --- | --- | --- |
| `operator` | operational risk, rollback, and how the product is deployed and run | the headline with the pull request link and narrative, then why, detail, limitations, and the migration step under its kind | the compare link and the upgrade guide |
| `contributor` | implementation detail and code changes | as operator, with implementation instead of detail | as operator |
| `end_user` | plain language, what people notice | the headline and the narrative, and the migration step under its kind when it is required or conditional | none |
| `support` | what customers may ask about, and what to tell them | the headline with the link and narrative, the migration step under its kind, and limitations | none |

![The audience list: four presets, the added Database administrators audience, and the added Support team audience marked Retired](assets/release-notes/rn-1-audiences.webp)

An audience has a **code** (lowercase letters, digits, and underscores,
starting with a letter; fixed once created), a **display name**, a
**communication intent** that the AI follows when it writes the audience's
narrative, a **template** for each change, and a [footer](#footer) for the note. Each preset's intent ends by saying when a change is
none of its audience's concern: for end users, build, CI, dependency, test, and internal
changes they cannot see. The operator intent asks for something to watch after deploying
only when the change or the [Project context](changes.md#project-context) names one. Templates are
[Mustache](https://mustache.github.io/mustache.5.html) and render one change as
Markdown with the variables `whatChanged`, `whyChanged`, `technicalDetail`,
`migrationStep`, `migrationKind`, `limitations`, `narrative`, `headline`, `relevance`,
`brief`, `reference`, `pullRequestNumber`, `pullRequestUrl`, and `linkedIssues` — a list whose items have `key`, `title`, `type`, `status`,
`recordedStatus`, `statusAtReview`, and `url`, escaped like any other tracker text
([Linked issues](sources.md#linked-issues)). `status` is the issue's status as of the
release's review, or the one recorded with the change when the issue could not be read
again; `recordedStatus` is the one recorded with the change, and `statusAtReview` the one
read at review, empty when it was not read. A status that is not finished, or that
ReleaseFlow cannot tell is finished, is empty in all three unless a person chose to show
it (see [Linked issues at review](#linked-issues-at-review)), so print it inside a section:
`{{#status}} ({{status}}){{/status}}`. `migrationKind` is `required`,
`conditional`, `recommended`, or `unspecified` for a step recorded before kinds
existed, and is empty without a step (see
[AI classification](changes.md#ai-classification-and-summaries)). Since Mustache cannot
compare values, the sections `migrationRequired`, `migrationConditional`,
`migrationRecommended`, and `migrationUnspecified` are each true for one kind.
`headline` is the audience's one-line headline, or `whatChanged` when it has none, so it
always has a value; `relevance` is `brief` or `full`, and the section `brief` is true for
a brief change (see [What each audience reads](#what-each-audience-reads)). The
summary values, `headline`, and `narrative` keep their Markdown, but any raw HTML in them is escaped, so a placeholder
such as `<id>` shows as written wherever the note is read. `reference` is how the change's source
names it: `#12` for a GitHub pull request, `!12` for a GitLab merge request, and the
issue key, such as `APP-12` or `ENG-12`, for Jira and Linear; `pullRequestNumber` is
the bare number whatever the source. A section such as
`{{#narrative}} — {{.}}{{/narrative}}` disappears when the value is empty. **Preview** renders a sample change. A template is checked when
it is saved: it must compile, use only these variables, and use `{{narrative}}`
rather than naming another audience.

The shipped templates lead with `**{{headline}}**`, and the detailed ones link a change
as `[{{reference}}]({{pullRequestUrl}})`. The operator, contributor, and support
templates print a change's limitations on a line of their own, **Limitations**
(**Giới hạn**), so what a change does not do yet is not lost in its detail; the end-user
template does not print them. They label a migration step by its kind:
**Required step**, **If it applies to you**, **Recommended step**, or the neutral
**Migration** for an unspecified one, so a step nobody called required is never
presented as one. Their detail lines (why, detail, and limitations) sit inside `{{^brief}}`, so a
brief change keeps its headline, its narrative, and its step, which is printed whatever the
relevance. The end-user template prints a required and a conditional step, and leaves out a
recommended or an unspecified one.
A preset whose template somebody changed, or that still has the one from 1.0.x, keeps it until the
preset is reset (see [Upgrading custom audience templates](#upgrading-custom-audience-templates)),
and an Organization created before the `support` preset can add an audience coded `support` and
reset it to the preset.

A new audience starts from a template with the headline, the narrative, and a step of any kind,
labelled in the Organization's output language. Keep the step lines outside `{{^brief}}`, or a
change that is brief for the audience loses its step. A language you add later starts as a copy of
the audience's main template, so translate the labels under **Language templates**.

### What each audience reads

For each audience, the AI says how much a change concerns it. It is told to decide in this
order: `none`, when the audience's intent says that a change like this is none or this reader
would neither notice nor need it; `full`, when the reader has to act or needs detail that the
headline can't hold; and `brief` in every other case. It also writes a **headline**, one line of
at most 20 words, beside the narrative. A headline that is
longer, runs over several lines, or remarks on missing evidence is dropped, and so is any
sentence of a narrative that remarks on it ("not provided", "not specified"). A remark that no step
is given ("no migration step is specified") is dropped too, and the rest of its sentence stays. An
unknown relevance reads as `full`.

A narrative's closing sentence that only says nothing needs doing, such as "No operational
changes are required." or "No action is required unless you want to use this feature in your
scripts.", is left out of the narrative. Only the last sentence is read, never a narrative's
only one, and only when it says nothing more: a reason, a condition, a "but", or "manual",
"immediate", or "at this stage" keeps it, and so does a sentence about what changed, such as
"No product behavior has changed." Nothing is left out of a breaking change or one with a
migration step, of a headline, or of anything a person wrote. The change page shows the
sentence under its narrative, after **Left out of the note:**, and the changes API gives it as
`leftOut`; it never reaches a note, a translation, or the AI. To keep it, write it back with
**Edit summary**, which clears `leftOut`. Narratives written before 1.5.0 are not filtered. See
[ADR-0035's amendment](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-23-a-narratives-closing-sentence-that-only-says-nothing-needs-doing).

A note leaves out a change that is `none` for its audience, unless the change is
breaking: a breaking change is in every note, and `none` on it reads as `brief`. A change
with no narrative for the audience (no AI, a failure, or an audience added later) is
included in full.

A **security change** is listed under **🔒 Security**, after the breaking changes,
whatever its category: a security fix is still a Fix everywhere else. A change that is
both breaking and security is listed once, under breaking changes, and starts with
**🔒 Security:** whatever the audience's template prints. A security change is in the
operator, contributor, and support notes even when it is `none` for them, and then reads
as `brief`; for an end-user or a custom audience it follows its relevance like any other
change, unless it is also breaking. See
[ADR-0037](adr/0037-security-changes-and-release-note-structure.md).

![An operator note: the breaking-change warning links the upgrade guide, then the breaking change and the 🔒 Security section](assets/release-notes/rn-12-operator-note.webp)

The counts and the breaking-change warning describe what the note shows, and every
change counts once, in the section it is listed in. An audience that nothing in the release concerns still gets its note: the title,
the release summary, and one line saying that nothing in the release concerns it.
Approval still writes one note per audience and language, and publication still needs
every note. An automation action does not deliver such a note: it is
[skipped](automation.md#runs) with `nothing_for_audience`, unless a person edited the note,
which is then delivered as written. See
[ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md).

![The preview of a release's note for the Database administrators audience, which nothing in the release concerns: the title, the release summary, and one line saying so](assets/release-notes/rn-22-nothing-for-audience.webp)

![An audience's template and footer in the editor, and its preview: a sample change followed by the footer](assets/release-notes/rn-2-template.webp)

### Footer

An audience's **footer** is a Mustache template rendered once, after the last section of
the note (or after the line saying nothing concerns the audience), from the release's own
values rather than a change's:

| Variable | Value |
| --- | --- |
| `version` | the release's version |
| `previousVersion` | the version of the [previous release](#releases), or empty |
| `compareUrl` | the code host's comparison of the previous version with this one, or empty |
| `upgradeGuideUrl` | the release's upgrade guide, or empty |
| `releaseUrl` | the code host's page for this version, or empty |

An empty value is false, so a line inside `{{#compareUrl}}…{{/compareUrl}}` disappears
when the release has no comparison, and `{{^previousVersion}}…{{/previousVersion}}`
shows only for a first release. Inside a section, `{{.}}` is the section's own value and
every other footer variable still has its value. A footer uses only these five
variables; a change's variables, such as `whatChanged`, are not in it, and the footer's
are not in an item template. A blank footer adds nothing. A footer is checked when it is
saved, like a template, and **Preview** renders the sample change followed by a sample
footer.

`compareUrl` and `releaseUrl` come from the Project's one code host, from the
coordinates it was connected with; ReleaseFlow never asks the provider, so rendering a
footer never calls the network, and a link can name a tag that does not exist yet.

| Source | `compareUrl` | `releaseUrl` |
| --- | --- | --- |
| GitHub | `https://github.com/{owner}/{repository}/compare/{previousVersion}...{version}` | `https://github.com/{owner}/{repository}/releases/tag/{version}` |
| GitLab | `{GitLab URL}/{project path}/-/compare/{previousVersion}...{version}` | `{GitLab URL}/{project path}/-/releases/{version}` |

A Project with no GitHub or GitLab source, or with more than one, gets neither link;
Linear and Jira sources do not count. `compareUrl` is empty without a previous release.
Each release's version is used, exactly as written, as its tag name: ReleaseFlow does not
add or remove a `v`, and there is no tag-prefix setting. When a Project's tags are not
its versions (`v1.2.0` tags for `1.2.0` versions, or a `server/` prefix), write the
links in the footer by hand instead of using these two variables.

The operator and contributor footers show two lines, each only when it has its link:
**Compare** (`So sánh`) links `previousVersion...version` to the comparison, and
**Upgrade guide** (`Hướng dẫn nâng cấp`) links **Read before upgrading** to the guide.
Neither links `releaseUrl`: a published note is often the GitHub release itself, where an
install link would point to the page it is on. A note keeps the footer it was approved
with, like its template.

![The end of the same operator note: its footer links the upgrade guide](assets/release-notes/rn-12-operator-note-footer.webp)

### Upgrading custom audience templates

1.6.0 prints a migration step whatever the relevance. Upgrading replaces a preset's template only
where it is exactly the one shipped from 1.1.0 to 1.5.1, in each language on its own (see
[Upgrading to 1.6.0](operations.md#upgrading-to-160)). Everything else stays as it is, and a brief
change can still lose its step there:

- **A custom audience**, such as a DBA audience, even one that started as a copy of a preset. One
  added on the Audiences page before 1.6.0 and left as it started prints no step at all.
- **A preset you edited.** Its untouched language templates are replaced.
- **A preset from 1.0.x.** It has no headline and no kinds of step. `operator` and `contributor`
  print every step, and `end_user` prints none. **Reset to preset** is the simplest way to bring
  it up to date. A reset also restores the name, the intent, the footer, and every language
  template.

To print the step in one of these, have these lines in its item template once, outside
`{{^brief}}` … `{{/brief}}`. If they are inside it, move them to just before that `{{^brief}}`;
in a template copied from a preset, a full change then reads exactly as before. Do this in the
main template and in each language template:

```text
{{#migrationRequired}}
  - Required step: {{migrationStep}}
{{/migrationRequired}}
{{#migrationConditional}}
  - If it applies to you: {{migrationStep}}
{{/migrationConditional}}
{{#migrationRecommended}}
  - Recommended step: {{migrationStep}}
{{/migrationRecommended}}
{{#migrationUnspecified}}
  - Migration: {{migrationStep}}
{{/migrationUnspecified}}
```

For readers who should see only the steps they can't do without, as the end-user preset does, keep
the first two. A note already approved or published keeps the template it was written with.

Audiences created before 1.1.0 keep their own templates, limitations and footer included. The
shipped operator and contributor audiences received the new footer in each of their
languages, since they had none, and the end-user and support audiences keep a blank one.
A custom audience, such as a DBA audience, starts with a blank footer. To give one the
limitations line and the footer, add this line inside its item template, where its other
detail lines are (inside `{{^brief}}` if it has one):

```text
{{#limitations}}
  - Limitations: {{.}}
{{/limitations}}
```

and write its footer, on the Audiences page or through `footerTemplateBody`:

```text
{{#compareUrl}}
**Compare:** [{{previousVersion}}...{{version}}]({{compareUrl}})
{{/compareUrl}}

{{#upgradeGuideUrl}}
**Upgrade guide:** [Read before upgrading]({{upgradeGuideUrl}})
{{/upgradeGuideUrl}}
```

For a Vietnamese template, the step labels are `Bước bắt buộc`, `Nếu áp dụng cho bạn`,
`Bước khuyến nghị`, and `Cách chuyển đổi`, and the others are `Giới hạn`, `So sánh`,
`Hướng dẫn nâng cấp`, and `Đọc trước khi nâng cấp`. A release note language other than the main
one has its own template and footer under **Language templates**. **Reset to preset** gives a shipped
audience its shipped footer in every language.

Since 1.2.0, a linked issue's `{{status}}` is its status as of the release's review, and
it is empty for an issue that is still open unless a person chose to show it. A template
that prints `({{status}})` bare then prints `()`. Wrap it in a section so that an empty
status prints nothing. A DBA audience's line, before:

```text
  - Tracked in [{{key}}]({{url}}): {{title}} ({{status}})
```

and after:

```text
  - Tracked in [{{key}}]({{url}}): {{title}}{{#status}} ({{status}}){{/status}}
```

Do the same in each language template (`Theo dõi tại` in Vietnamese). The shipped
audiences print no linked issue, so none of them changes.

An Organization keeps between 1 and 20 audiences. An audience cannot be deleted
while something still names it: a release note, an automation rule's action, or an
automation run's history. A rule that is enabled or disabled can be pointed at another
audience first. An archived rule cannot be changed, and run history keeps the
audience it delivered to, so either keeps the audience for good; a refusal says
which of these holds it. A preset can be reset to its shipped version in the current
output language, and so can an audience your team added under a shipped code (`operator`,
`contributor`, `end_user`, or `support`), which becomes a preset from then on. See [ADR-0011](adr/0011-audience-release-notes.md).

### Retiring an audience

An audience nobody writes for any more can be **retired** instead of deleted, which works
even while notes, rules, or runs name it. Open it on the **Audiences** page and choose
**Retire audience**; the list then marks it **Retired** and says who retired it and when.
From the next approval a retired audience gets no note, the AI is not asked for its
narrative, and nothing is translated for it. Everything it already has stays: its
templates, its footer, the narratives its changes carry, and every note written for it,
which still opens and downloads. A release approved before the retirement keeps its note
for the audience until it is approved again. The retirement confirmation lists the
enabled automation rules that deliver the audience: their action for it is
[skipped](automation.md#runs) rather than failed, and enabling a rule that delivers a
retired audience is refused.

![An audience's Manage audience card with Retire audience open: what retiring does, the enabled rule that delivers it, and Retire this audience](assets/release-notes/rn-17-retire-audience.webp)

![A retired audience's card: who retired it and when, that it gets no note, narrative or translation, and Bring back](assets/release-notes/rn-18-retired-audience.webp)

**Bring back** makes it active again, and the page says who brought it back and when. A
change the AI classified while the audience was retired has no narrative for it; its note
still includes the change under the neutral headline (`whatChanged`), with no narrative,
and never leaves it out. The release's **Review** tab lists those changes under
**Changes with no narrative for an audience**, so a person writes the narrative with
**Edit summary**, or asks the AI for only the missing narratives. The button shows the
request's rough size in tokens, worked out from its text without sending anything; the
answer adds those narratives and changes nothing else about the change. Through the API, a
release in review or approved lists them as `missingNarratives` (`changeId`, `reference`,
`title`, `audienceNames`, `estimatedTokens`), and any member asks the AI with
`POST /api/projects/{projectId}/changes/{changeId}/missing-narratives`, which answers the
change. A change the AI did not classify, or had too little to summarize (see
[AI classification](changes.md#ai-classification-and-summaries)), is refused with
`409 change_not_eligible_for_ai`, and the second is never listed; a person writes its narratives;
without AI the answer is `503 ai_classification_unavailable`, and a failed request
`502 ai_classification_failed`, which records nothing.

![Changes with no narrative for an audience, each with the audiences it lacks and Ask the AI with its estimated tokens](assets/release-notes/rn-19-missing-narratives.webp)

![The preview of a brought-back audience's note before its narratives exist: each change under its neutral summary in bold](assets/release-notes/rn-21-restored-note.webp)

An Organization always keeps at least one active audience: retiring the last one is
refused, and so is deleting the last active one. Every retirement and return is recorded
with the administrator's name at the time. See
[ADR-0044](adr/0044-retire-an-audience.md).

Every audience endpoint is for administrators only:

```text
GET    /api/audiences
POST   /api/audiences                          {"code", "displayName", "communicationIntent", "templateBody", "footerTemplateBody"}
GET    /api/audiences/{audienceId}
PUT    /api/audiences/{audienceId}             {"displayName", "communicationIntent", "templateBody", "footerTemplateBody"}
PUT    /api/audiences/{audienceId}/templates/{language}   {"templateBody", "footerTemplateBody"}
DELETE /api/audiences/{audienceId}
POST   /api/audiences/{audienceId}/retire
POST   /api/audiences/{audienceId}/restore
POST   /api/audiences/{audienceId}/reset-to-preset
POST   /api/audiences/preview                  {"templateBody", "footerTemplateBody"} -> {"markdown", "html"}
```

An audience returns `footerTemplateBody` beside `templateBody`, and
`footerTemplateVariants` beside `templateVariants`, each keyed by language. A request that
leaves `footerTemplateBody` out keeps the footer the audience or language has, and a new
audience then has none, so callers written before footers keep working. An audience also
returns `retiredAt` and `retirerName`, both `null` while it is active.

| Situation | Response |
| --- | --- |
| A member, not an administrator | `403` |
| A missing field, or a code that is not `[a-z][a-z0-9_]*` | `400 validation_failed` |
| A template or footer that does not compile or uses an unknown variable | `400 template_invalid` |
| A template naming `narratives.<code>` | `400 template_narratives_path` |
| The code is already used | `409 audience_code_taken` |
| The Organization already has 20 audiences | `409 audience_limit` |
| Deleting the last active audience | `409 audience_last` |
| Retiring the last active audience | `409 audience_last_active` |
| Retiring an audience that is retired, or bringing back one that is not | `409 audience_already_retired`, `409 audience_not_retired` |
| Deleting an audience that has release notes, that an automation rule's action delivers to (enabled, disabled, or archived), or that a run's history names | `409 audience_in_use`; `detail` says which |
| Resetting an audience whose code no shipped audience has | `409 audience_not_preset` |
| A language template for a language that is not a release note language | `400 template_language_not_targeted` |
| An unknown or foreign audience | `404 audience_not_found` |

## Release note languages

By default every note is written in the Organization's output language. An
administrator can choose up to five **release note languages** at the top of
the Audiences page, or with `PUT /api/organization/release-languages` and
`{"targetLanguages": ["en", "vi"]}`; every member can read them with `GET`.
Tags are canonicalized and repeats dropped; an empty list, more than five, or
an invalid tag returns `400 invalid_release_languages`. Approving a release
then writes one note per audience and language, so four audiences in English
and Vietnamese make eight notes.

Each audience has its own template for every release note language that the
output language does not cover, created when the language or the audience is
added: a shipped audience starts from its shipped template in that language,
with translated labels, and any other audience from a copy of its main
template. Edit them under **Language templates** on the audience's page or
with `PUT /api/audiences/{audienceId}/templates/{language}`. Resetting a shipped
audience resets these templates too.

A change's summary, headlines, and narratives are written in the language the AI (or a
person) used; a relevance is not text and is never translated. For a note in another language they are translated with
[DeepL](https://developers.deepl.com/docs) after approval, never inside it:

```sh
export RELEASEFLOW_TRANSLATION_PROVIDER=deepl   # the default is disabled
export RELEASEFLOW_DEEPL_API_KEY=...            # a key ending in :fx uses the free API
# RELEASEFLOW_DEEPL_BASE_URL overrides the host chosen from the key.
```

Translations are queued per change and language, and a background worker sends
them to DeepL in batches. A translated text is cached for the Organization, so
the same text is never sent twice, and an unchanged summary is never translated
again, even when a release returns to draft and is approved again. A rate limit,
a server error, or a network failure is retried up to five times with growing
delays; any other failure is final. A pull request title used in place of a
missing summary is not translated.

DeepL also receives the Project's [context](changes.md#project-context) as its
`context`, which guides the translation and is neither translated nor billed. It is
part of what a translation is cached by: editing it translates again at the next
approval, and an unchanged context still never sends the same text twice.

The release's own **summary**, the line under the note's heading, is translated the
same way. A person writes it, in the Organization's output language, so a note in that
language prints it as written and a note in any other language waits for its
translation like a change's content. The translation never replaces what was typed:
the release keeps its summary, and only the note in the other language reads the
translated text. A release with no summary has nothing to translate.

Until its translations are in, a note shows the untranslated text and is
**Translating**; the release page updates by itself when they arrive. A note
whose translation failed, or that needs translation while the provider is
disabled, is **Not translated**. **Retry translations** starts the failed ones
over, and editing such a note by hand makes it ready. A release is published only
when every note is ready: otherwise publishing returns
`409 translations_not_ready`, and the database refuses it as well. Editing a
summary after approval translates the new text. See
[ADR-0015](adr/0015-multilingual-release-notes.md).

![Seconds after approving v1.6.0: six Vietnamese notes are translating, Contributor · vi shows Translating and still the English summary, and the release details show the summary and no upgrade guide](assets/release-notes/rn-3-translating.webp)

![The Vietnamese Contributor note of v1.2.0 once its translations arrived: the release summary and every change are in Vietnamese, and the glossary was Sent with every translation](assets/release-notes/rn-4-translated.webp)

```text
GET  /api/organization/release-languages
PUT  /api/organization/release-languages                               {"targetLanguages"}
POST /api/projects/{projectId}/releases/{releaseId}/translations/retry
```

### Glossary

Machine translation turns product terms into words that mean something else: without
help, DeepL wrote dbvault's "console" as *giao diện dòng lệnh* (command-line interface),
"image" as *hình ảnh* (picture), and "pull request" as *yêu cầu kéo*. The Organization's
**glossary**, on the **Glossary** page, fixes that for every note it translates. It holds
two kinds of entry:

- a **kept term** stays in English in every language: `CLI`, `console`, `image`,
  `pull request`. DeepL still writes the sentence around it and may adapt its form to the
  language, so dbvault's "images" came back as *các image*: a kept term is not frozen
  text;
- a **fixed translation** always becomes the same words between two languages, named by
  their primary language: `en → vi`, "storage" → *lưu trữ*. It wins over a kept term with
  the same text, for its two languages only.

Administrators edit it and every member can read it. Nothing is added on its own: the page
offers a list of terms common in software release notes, and only the ones an
administrator ticks are kept. A term is 1 to 100 characters on one line, the glossary
holds at most 500 entries, and uniqueness is exact: "Image" and "image" are two entries.
A lowercase entry usually keeps the capitalized word at the start of a sentence too, but
not always: DeepL still translated "Migration" and "Secrets" there in the notes ReleaseFlow is
tested with. Adding the capitalized form as its own entry has a cost. In ADR-0036's checks, a dictionary holding
both "image" and "Image" kept "Image" but translated the lowercase "image" later in the same
sentence, which "image" alone had kept. So the second form can trade the word at the start
of a sentence for the same word everywhere else. Add it only for a word DeepL still changes,
and read the lowercase word in the next translated note; if it is translated now, remove the
second form again.

![The Glossary page: the terms kept as written in every language, the fixed en → vi translations, and the DeepL sync state of the pair](assets/release-notes/rn-10-glossary.webp)

A glossary steers DeepL; it does not bind every word. DeepL can still translate a kept
term inside a longer phrase: with "image", "secret", and "container" kept, dbvault's notes
still got "container images", "emulator image", and "repository secrets" translated, and
once a sentence-initial "The console". When DeepL translates a term inside a phrase, add
the phrase as its own kept term (`container images`, `repository secrets`).

Each language pair the Organization translates is one dictionary in a DeepL glossary,
whose version is the hash of what is sent. Approval only records that a pair is wanted,
and a background job syncs it to DeepL outside any transaction, retrying a rate limit, a
server error, or a network failure up to five times. Translations of the pair wait for
that sync, then carry the glossary beside the Project's context. Its version is part of
what a translation is cached by, so:

- an edit translates again at the next approval, including the release's own summary;
- an edit that leaves the dictionary as it was, such as deleting a term and adding it
  back, translates nothing again;
- an Organization with no glossary sends exactly the requests it sent before.

A glossary never holds up a release. A pair DeepL serves no glossary for, or whose sync
failed, is translated without it, and for each language the release page says whether
the glossary was **Sent with every translation**, is still being waited for, or was **Not
applied**, and why: the pair is unsupported, the sync failed, or DeepL answered in the
source language with the glossary. **Sent with every translation** means the glossary went
with every translation into that language, not that DeepL kept every term; read the note,
and add a phrase DeepL translated as its own kept term. The glossary never reaches the AI.

When DeepL answered some texts in the source language, the page says how much of the language
used the glossary, such as "Applied to 16 of 17 texts", with how many were translated without it
and why. A text here is one field a translation holds, such as a change's summary, a narrative,
or the release summary, so a text two changes share counts once in each; it is not the count of
characters an edit or a retry sends, which takes each distinct text once per language. The page
offers no retry for that reason: a retry sends those texts with the glossary again, and they
usually come back the same way, so edit the note if a term matters. For a sync that failed, an
approved release offers **Retry translations**, which first names the characters it would send,
counted without sending anything, and tries the sync again. A release approved before this
change has no counts and reads as before.

![The notes of an approved release: the glossary was Sent with every translation into vi](assets/release-notes/rn-11-glossary-state.webp)

A translation that comes back in its source language is not stored as one. For a
Vietnamese note, a sentence with at least three words left to translate and no Vietnamese
diacritic fails; for a language in another script, such as Japanese or Russian, a
sentence with no character of that script fails. Kept terms, code, URLs, paths, and words
like `MongoDB` are left out of the count. A failing answer is translated once more without
the glossary, and if it fails again the note is **Not translated**, like any failed
translation. Other Latin-script languages have no such check yet. See
[ADR-0036](adr/0036-translation-glossary.md).

With a glossary, DeepL changes the letter case of some code-like words: `<backup-id>`
came back as `<BACKUP-id>`, and `dbvault-cli` as `dbvault-CLI`. A translation therefore
keeps the source's **placeholders** (`<`, a letter, then letters, digits, hyphens, or
underscores, then `>`) and its **hyphenated names written in lowercase** as the source
writes them: where a translation differs from one in letter case alone, the source's
form is put back, and nothing else changes. **Names with a dot**, such as
`cli.properties` or `README.md`, get the source's letter case back too, whatever it is.
A word the source writes in two cases is left as DeepL wrote it, and so is a plain word:
"Docker" for "docker" stays. This happens when a translation is recorded, from DeepL or
from the cache, and again whenever it is read, so a translation made earlier is
corrected at the next approval without a request, and nothing that is sent changes. A
placeholder DeepL drops is left out and logged. See
[ADR-0040](adr/0040-translation-placeholders.md).

DeepL also translates the words inside a **code span**: `under 1 s` came back as `dưới 1
giây`. A code span tells the reader to type or look for exactly that text, so a
translation keeps the source's spans too. A span whose text the source writes stays as it
is, even where the source writes it without one: DeepL adds spans around names such as
`--target-id`, so a translated note can have spans the original doesn't. The spans DeepL
translated get the source's text back, in order, when there are as many of them as source
spans the translation lost. Otherwise they are left as DeepL wrote them and the count is
logged. A text holding a fenced code block or a double-backtick span keeps its spans as
written. If DeepL both reorders two spans and translates them, each gets the other's text;
that is the known limit of pairing in order.

So write a name the reader must find as written, such as a field, a parameter, or a string
the interface prints in English, in a **code span**: `limit`, not 'limit'. Text in quotes is
translated like any other text, because quotes hold ordinary words as often as names.

```text
GET    /api/glossary
GET    /api/glossary/suggestions
POST   /api/glossary/kept-terms                    {"terms": ["console", "CLI"]}
DELETE /api/glossary/kept-terms/{termId}
POST   /api/glossary/translations                  {"sourceLanguage", "targetLanguage", "sourceTerm", "targetTerm"}
DELETE /api/glossary/translations/{translationId}
```

`POST /api/glossary/kept-terms` adds every term or none. `GET /api/glossary` returns
`keptTerms`, `translations`, `entryLimit`, and `pairs`: for each language pair the
Organization translates, `entryCount` and a `status` of `empty`, `not_synced`, `pending`,
`synced`, `outdated` (edited since its sync), `unsupported`, or `failed` with its `error`.

| Situation | Response |
| --- | --- |
| A blank, overlong, or multi-line term, an unknown language, or the same language twice | `400 validation_failed` |
| A term the glossary already has, kept or for that pair | `409 glossary_term_taken` |
| More than 500 entries | `409 glossary_limit` |
| An unknown or foreign entry | `404 glossary_term_not_found` |

**DeepL API Free holds one glossary.** Each Organization uses one glossary of the DeepL
account, and an API Free account holds only as many as its plan allows, which was one when
this was tested. On such a key, the first Organization to sync gets the glossary; every
other Organization's sync fails at once with `quota_exceeded` (DeepL's `456`, which is
never retried), its release page says the glossary was not applied, and its notes are
translated without one. ReleaseFlow never deletes a glossary in DeepL.

### Words that may not be Vietnamese

DeepL translates each text on its own, and now and then leaves a word in another language:
in the notes ReleaseFlow is tested with, it wrote the German "skript" where the rest of the
notes say "tập lệnh". Under each Vietnamese note, the release page lists **Words that may not
be Vietnamese**: the words of DeepL's answers that are written in Latin letters, are not spelled
as a Vietnamese syllable, and are neither in the text DeepL was sent nor in the glossary. A
listed word can be right, such as a loanword or a name; the list only points at what to read.

![Words that may not be Vietnamese, under a Vietnamese note: "skript", the label, and the line saying DeepL wrote them, a listed word can be right, and nothing is changed or blocked](assets/release-notes/rn-33-foreign-words.webp)

These are never listed:

- anything in a code span, a URL, a path, a file name, a flag (`--target-id`), or an
  identifier (`retention_days`, `cli.properties`);
- a word with a capital after its first letter (`API`, `CLI`, `PRs`, `MongoDB`, `dbVault`); a
  word that only begins with a capital, such as "Skript" at the start of a sentence, is checked
  like any other;
- letters touching a digit, as in `V14` or `S3`, a version such as `v1.4.0`, and single
  letters;
- a word that a word of its source text begins with, ignoring case, since Vietnamese does not
  inflect: "client" for "clients", "logic" for "logical"; a word ending in a consonant and "y"
  also when its source has the "ies" form, as "proxy" for "proxies";
- the glossary's terms, kept or fixed.

A word is judged in its composed form and without its tone, so "hoà" and "hòa", however they
are encoded, are the same syllable; the list shows each word as DeepL wrote it. The check
prefers silence to noise: an English word spelled like a Vietnamese syllable, such as "can",
is missed rather than listed.

The list is evidence for the people who review a release, and nothing else. Nothing is
changed, blocked, retried, or added to the glossary because of it, and approval and publication
never wait for it. It calls neither DeepL nor the AI: it reads the answers ReleaseFlow already
has. It is on the release page, on a correction's preview, and in the API as `foreignWords`,
and never on the public changelog, in its feed, or in anything an Action delivers. Once a
release is published, its page lists the words of the revision each note shows, so a revision
a person wrote shows none.

Only Vietnamese notes are checked. A note in another language, a note a person edited, a
revision a person wrote, and a note written before this check existed list nothing, and their `foreignWords`
is `null`. The list is written with the note and frozen with it at publication, and a revision
that is rendered or translated again keeps its own, so its preview shows whether the word is
gone before you save. To change the word, correct the note, or give its source term a fixed
translation in the [glossary](#glossary) for the next release.

### Terms translated more than one way

DeepL translates each text on its own, so one term can read differently from text to text: "client"
as "máy khách" in one narrative and "khách hàng" in the next. When an AI provider is configured,
an administrator can ask it to compare a release's texts with their translations and list such
terms. A check runs only when somebody asks for it, and it is evidence for reviewers: it changes and
blocks nothing ([ADR-0049](adr/0049-terms-translated-more-than-one-way.md)).

**Ask for a check.** On the page of an approved or published release, under **Terms translated more
than one way**, each translated language says what asking would send: how many texts, to which
provider, and about how many input tokens. The estimate is the request's length divided by four, and
the real count depends on the model. The answer, and any reasoning, is billed as output on top. Asking
sends one request and never repeats it on its own. Only one check per language runs at a time, and the
page reloads when the answer arrives. A check may take five minutes, or
[`RELEASEFLOW_AI_TIMEOUT`](configuration.md#ai) when that is longer.

**What is sent.** The texts that the release's notes in that language print, each with its
translation, and the two languages. Nothing names the Organization, the Project, or the release, but
the texts themselves are what your notes say. The page names every text it leaves out and why:

| Reason | Meaning |
| --- | --- |
| No stored translation | A note shows the text in its own language, because nothing was translated |
| Written in another language | The Organization changed its output language, so the release holds texts in two; a check compares those in the language most of its changes were written in |
| No compared note prints it | Normal: a template prints **What changed**, for example, only for a change without a headline |
| No compared note has this change | Normal: the change concerns none of the compared audiences |

The last two stay folded, because a large release can have dozens. A note a person wrote or edited is
no translation, so it isn't compared, and the page names its audience.

**Read the result.** Each term has the different ways it was translated, and each way opens the texts
it was found in. ReleaseFlow keeps a term only when it finds the term in each cited source, each way in
its cited translation, and at least two ways across at least two texts. It can't tell whether a way
really translates the term. A term the [glossary](#glossary) already holds is left out of the list and named
below it, with the entry that left it out.

**One check doesn't find everything.** The AI lists some of the terms that vary, and another check of the
same texts can list others. gpt-6-luna was asked three times about each of two releases of dbvault, the
project ReleaseFlow is tested against. For v1.4.0, 5 of the 13 terms it listed were in all three answers.
For v0.2.0, a larger release, 3 of 25 were, and two of the three answers missed "client", which reads
three ways there. So an empty list doesn't prove that the translations agree, and a second check can be
worth its cost. The page keeps the newest list while another check runs, and when that check fails. A new
check replaces the list when its answer arrives.

To settle a term, give it a fixed translation in the [glossary](#glossary). Beside each way, **Add to
the glossary** opens the glossary's own form with the term and that way filled in, for an administrator.
Nothing is saved until you add it, so correct the words first if you need to: they are written as the
text writes them, capital letters included. A term or a way longer than 100 characters has no link,
because the glossary doesn't take it. The next release uses the entry;
for this one, [translate a published note again](#correcting-a-published-note) or edit it.

**When it doesn't finish.** The page says why a check failed and the tokens the provider reported: an
answer that was refused or cut off may still be billed. Ask again when you want to. If the
translations change before the check starts, nothing is sent. If they change afterwards, the result
stays and says that it was made from earlier translations.

A deployment limits how large one check may be with
[`RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`](configuration.md#ai). A release over the
limit says so and can't be checked.

Results are on the release page and in the API (`GET …/releases/{releaseId}/term-checks`), for every
member. They are never on the public changelog, in its feed, or in anything an Action delivers.

## Releases

Open **Releases** to prepare a Project's releases. The page creates a release
with a version (up to 50 characters), an optional summary, an optional
planned release time in UTC, an optional **upgrade guide**, and the **previous
release**, and lists the Project's releases with status
filters and counts. A Project can prepare several releases at once, and each
change belongs to at most one release.

![A Project's releases by status: four published, none in draft, review, or approval](assets/release-notes/rn-5-releases.webp)

The **upgrade guide** is an absolute `http://` or `https://` address of at most 2,000
characters, without a user name or password; a query and a fragment are allowed. When the
release has breaking changes, the warning in every note links **read the upgrade guide**
to it, and an audience's [footer](#footer) that includes it links it on every release, with or
without breaking changes; the operator and contributor presets do. The **previous release** is a published
release of the same Project that the notes compare this one with. A new release follows
the Project's most recently published release unless a person chooses another or none;
the choice stays when another release is published later. The previous release can be
changed only while the release is a draft; the upgrade guide, like the summary, also while it
is in review or approved (see [Editing an approved release](#editing-an-approved-release)).

A release moves through four steps, shown at the top of its page:

1. **Draft.** Add changes that have finished processing, by hand or with
   **Add all available**. A change that still needs review can be added; the
   release's review settles it. A change an administrator
   [excluded from releases](changes.md#excluding-a-change-from-releases) is not
   offered. **Add all available** leaves out a tracker change whose work already shipped,
   and names each one (see [After the release](#after-the-release)). Edit the version and
   summary, remove changes,
   then **Request review**, which needs at least one change.
2. **In review.** The change list is fixed except for rejections. On the
   **Review** tab, each change gets a decision: **Approve as shown** confirms
   its category, breaking flag, and security flag, **Edit classification** corrects
   them, and
   **Reject** removes the change from the release so it becomes available for
   another one. Approving and editing record the reviewer on the change itself,
   exactly like a review in the Change Inbox, with an optional note. Each one is
   also kept: under each change, **Reviews (n)** lists every review of it, newest
   first, from the Inbox, from a release's decisions with that release's version,
   and from a fold, the way the Change Inbox does (see
   [Human review](changes.md#human-review)). Rejecting, returning to draft, and
   discarding the release leave that list as it is. **Narratives (n of m)**, under each change
   while the release is in review or approved, shows every active audience's narrative of
   the change beside its evidence. It counts the narratives with words in them, of all active
   audiences, so "Not for them" with no text isn't counted. The evidence is what changed, its
   limitations and migration step, its changed files, and its description, folded and cut after
   4,000 characters. The files' heading counts them all, the first ten are listed and up to
   ninety more under **Show n more**, and a longer list says first that it is cut and links to
   [every file](changes.md#change-inbox). With no list, it says whether the source does
   not report changed files or they could not be listed, and a link opens the change's
   linked issues and review reasons in the Change Inbox. On a wide screen the evidence stays in
   view beside the narratives and scrolls on its own, with the keyboard too. Each
   audience's line says what its note will do: the relevance the note reads the change with,
   the sentence left out of the narrative, [the passage the AI
   quoted](changes.md#what-a-narrative-rests-on) or that it quoted none, "Not in this audience's note" for a change that is
   not for that audience, or, when there is no narrative, that the note shows the change with
   its neutral summary, or under its title. A claim that only one narrative makes, or that neither
   the description nor a changed file supports, deserves a second look. It is evidence only: the panel flags, decides, and
   blocks nothing. An Unknown
   change must be edited. **Approve release** becomes available once every
   change has a decision. A change whose title is fewer than three words, once
   its Conventional Commit prefix and issue keys are removed (`fix`,
   `update deps`), is marked **Needs a summary** unless a person wrote its
   summary, or the AI wrote one from a description of at least ten words (HTML
   comments not counted) whose context it did not find insufficient. A title that
   short cannot stand alone in a note, and an AI given nothing else can only
   restate it, so approval waits until a person writes the summary.
3. **Approved.** The approver and time are recorded, and a release note is
   written for every audience in every release note language from its
   template (see [Release note languages](#release-note-languages)). Check each
   note's tab,
   edit a note's Markdown if needed (the note becomes **Manual** and no longer
   follows its template), then **Publish release**.
4. **Published.** See [Publishing](#publishing).

![Creating v1.3.0 with a summary, no upgrade guide, and v1.2.0 as the previous release, adding every available change, and requesting review: 17 changes wait for a decision](assets/release-notes/rn-6-add-all.webp)

![The narratives panel of a change: the evidence beside what each audience reads; only End user's narrative says "largest to smallest", a claim the evidence does not make, and the source reports no changed files](assets/release-notes/rn-34-narratives-panel.webp)

Any member can take every step, so one person can prepare, review, approve, and publish
the same release. ReleaseFlow records who reviewed each change, who approved, and who
published, but it does not require two different people.

### Linked issues at review

Requesting review reads every issue linked to the release's changes again, from Jira or
Linear, in the background: a status read when a change was recorded may be weeks old. The
Review tab says while the read is running, and whether an issue could not be read. A read
that fails is tried again after 2, 4, 8 … seconds, five attempts in all; an issue still
unread keeps the status recorded with its change. Returning to draft and requesting review
again reads every issue again.

A note shows an issue's status only when the issue is finished: Jira's **Done** category,
or a Linear issue that is completed or canceled. An issue recorded before 1.2.0, or read
from a tracker that did not say, counts as not finished. Under **Linked issues still
open**, the Review tab lists each issue whose status is not finished while its change
ships, with **Show this status**: a member who chooses it lets every note print that very
status, and ReleaseFlow records who and when. The issue then moves to **Open statuses the
notes show**, which lists, while the release is in review or approved, each issue whose
open status a person accepted: its key, the status the notes print, who accepted it under
the name they had then, and when. A later read that returns another status takes it off
that list and asks again. The release's `GET` carries the same on each of its
`linkedIssues`: `key`, `status`, `open`, `accepted`, `accepterName`, and `acceptedAt`; the
notes print `status` when `accepted` is `true`. The warning never holds up approval or
publication. Notes are written at approval
from the statuses read by then; a read that finishes later writes again the notes that
still follow their template, until the release is published.

![A release in review whose linked issues were read again: DBV-53, linked from #69, is still In Progress, with Show this status](assets/release-notes/rn-16-issues-at-review.webp)

![Open statuses the notes show: an issue still In Progress, accepted by an administrator with the time](assets/release-notes/rn-20-accepted-statuses.webp)

### Folding a tracker change into its code change

A Jira or Linear change and the pull request that did the work are one piece of work, and
should be one item in a note. While a release is in review, the Review tab suggests
folding a **tracker change** into a **code change** of the same release when the code
change lists the tracker change's key among its [linked issues](sources.md#linked-issues),
or when a person confirmed the two as a
[possible duplicate](changes.md#review-signals). Each suggestion says which.

A suggestion is evidence only, and nothing is folded on its own. Folding takes a reason,
which ReleaseFlow fills in, such as "`OPS-7` is tracked by `#30`, which carries the
release-note entry.", and which can be edited; it is kept with the fold. A member chooses:

- **Fold, and exclude … from releases** (administrators, the first button for them)
  excludes the tracker change from every release, so no release offers it again. See
  [Excluding a change from releases](changes.md#excluding-a-change-from-releases).
- **Fold, and reject … from this release** takes the tracker change out of the release as a
  review decision would. It stays available to later releases, which mark it as shipped
  with the code change (see [After the release](#after-the-release)).
- **Not the same work** dismisses the suggestion: both changes stay, and no suggestion for
  that tracker change is offered again in this release.

The suggestion says what each removal leaves before you choose.

![Folding suggestions on v1.6.0's Review tab: fold OPS-22 into !18, which names it as a linked issue, with a prefilled reason, Fold and exclude first, Fold and reject, and Not the same work](assets/release-notes/rn-14-folding.webp)

Either fold keeps the issue as linked context of the code change, adding it from the
tracker change when the code change did not list it yet; an issue added that way is read
from its tracker as of this review, like the others. Either fold also keeps the work's
flags: the code change becomes breaking or security when the tracker change is. The
suggestion says so first, such as "Accepting marks #30 security, as OPS-7 is", and
accepting records it as the review of the code change and as its decision in the release,
which names the folded change. A code change still Unknown needs a category first:
`400 invalid_fold_decision`. Each suggestion is decided once,
with who decided and when; a release returned to draft keeps its decisions. The code
change's item on the Review tab says each tracker change folded into it, by whom, and why.

A pair with nothing that ties them, such as a story and the pull request written for it on
its own, is not suggested. **Fold into…** on the tracker change's item lets a reviewer choose
the code change of this release that carries its work: the same reason and removals, and
every guarantee above, with the evidence recorded as chosen by that person. Each choice
says first which flag it would add, such as "`#27` docs: S3 storage guide: becomes
security". A pair dismissed as not the same work cannot be folded this way, but the tracker
change can still be folded into another code change. If the pair has a suggestion not yet
decided, choosing it decides that suggestion. ReleaseFlow does not suggest pairs by a lower
similarity: inside dbvault's releases, the story and pull request written apart score no
higher than different work does
([ADR-0041](adr/0041-linked-context-and-folding.md#amendment-2026-11-30-after-the-release-and-without-evidence)).

![OPS-22's review card with Fold into… open: !18 chosen as the code change and the reason written, before folding](assets/release-notes/rn-27-fold-into.webp)

![#67 after OPS-17 was folded into it: its decision is Edited by dbvault Lead, and it was marked security when OPS-17 was folded in](assets/release-notes/rn-15-folded-decision.webp)

```text
POST /api/projects/{projectId}/releases/{releaseId}/linked-issues/acceptance
     {"tracker": "JIRA" | "LINEAR", "key", "status"}
PUT  /api/projects/{projectId}/releases/{releaseId}/folding-suggestions/{trackerChangeId}/decision
     {"codeChangeId", "decision": "ACCEPT" | "DISMISS", "removal": "REJECT" | "EXCLUDE", "reason"}
POST /api/projects/{projectId}/releases/{releaseId}/folds
     {"trackerChangeId", "codeChangeId", "removal": "REJECT" | "EXCLUDE", "reason"}
```

All three answer with the release, whose `linkedIssueRead` is `PENDING`, `RUNNING`,
`SUCCEEDED`, or `FAILED` (absent before review is requested), and which lists
`linkedIssues` (each with `tracker`, `key`, `recordedStatus`, `statusAtReview`, `read`,
`status`, `open`, `accepted`, `accepterName`, and `acceptedAt`), `foldingSuggestions` (each
with `addsBreaking` and `addsSecurity`), and `foldDecisions` (each with `evidence`:
`LINKED_KEY`, `CONFIRMED_DUPLICATE`, or `CHOSEN`, and its `reason`, which a reject recorded
before `V43` has none of). A decision a fold made names the tracker change in
`foldedChangeId`. A fold and a suggestion's decision each take the release's lock first.

| Situation | Response |
| --- | --- |
| Accepting a status other than the one read last | `409 linked_issue_status_changed` |
| Accepting a status of an issue no change of the release links | `404 linked_issue_not_found` |
| Accepting a status while the release is a draft or published | `409 release_status_conflict` |
| Deciding a suggestion that is not offered, or was decided | `404 folding_suggestion_not_found` |
| Accepting without `removal`, folding without a reason (a reject or an exclude), or a fold that adds a flag to an Unknown change | `400 invalid_fold_decision` |
| Folding by hand a change that is not in this release, or one that already left it | `400 invalid_fold_decision` |
| Folding by hand anything but a Jira or Linear change into a GitHub or GitLab change | `400 invalid_fold_decision` |
| Folding by hand a pair dismissed as not the same work | `400 invalid_fold_decision` |
| Folding by hand while either change is processing | `409 change_processing` |
| Folding while the release is not in review | `409 release_status_conflict` |
| A member excluding | `403` |

#### After the release

A fold that rejects leaves the tracker change available, and its code change ships with the
release. A later release marks such a change in **Available changes** and in its own list:
"`DBV-49`: its work shipped in v1.3.0 with `#65`.", one sentence for each code change that
carries it, the latest first, as in the reason **Exclude: already shipped** fills in. Its work
shipped when a code change of a
published release lists the tracker change's key from the same tracker among its linked
issues (an accepted fold adds it), or a person confirmed the two as duplicates. The mark
reads stored data, calls no tracker, and is evidence only: it removes and blocks nothing.

- **Add all available** leaves such a change out and says so: "Left out 4 tracker changes
  whose work already shipped: DBV-49 (#65, v1.3.0), …". A tracker change whose other code
  change is in this release, or among the changes added, is still added, so its folding
  suggestion is offered. Adding a change by name adds it as before.
- **Exclude: already shipped** (administrators) excludes an available one, with a reason
  ReleaseFlow fills in from every code change and release that carries the story, the latest
  first, such as "`DBV-49` shipped with `#65` in v1.3.0, `#63` in v1.2.0, which carry its
  release-note entries.". A change in the release is removed or rejected first, since an
  excluded change is in no release.
- The [Change Inbox](changes.md#where-a-change-went) says which release a change is in, and
  each fold that took a tracker change out of one.

![A tracker story whose work shipped: available, marked "its work shipped in v1.5.0 with !17", with Exclude: already shipped and its prefilled reason](assets/release-notes/rn-32-shipped-mark.webp)

`GET …/available-changes`, a release's `changes`, and the changes API give each change's
`shippedWith`: a list of `changeId`, `reference`, `releaseId`, and `version`, empty for a code
change and for a tracker change whose work has not shipped.


Until it is published, a release can be scheduled or unscheduled, returned to
draft (from review or approval, clearing its decisions and approval but not
the reviews on its changes), or discarded (its changes become available
again). Returning to draft also deletes the release notes; approving again
writes new ones.

![The planned release time of a release, in UTC](assets/release-notes/rn-8-planned-time.webp)

Before approval, the preview shows what each audience's note would say. A note
starts with the release title and summary and a **What's New** overview with
counts, warns about breaking changes, and lists breaking changes first, then
security changes, features, fixes, performance, documentation, and maintenance, and
ends with the audience's footer. Each change is
written by the audience's template from its neutral summary and the audience's
narrative; without a summary, the pull request title is used, with its
Conventional Commit prefix removed. Labels are English or Vietnamese, following
the output language.

![A release's notes, one per audience and language; the operator note was edited by hand and is marked Manual](assets/release-notes/rn-7-manual-note.webp)

During review and after approval, **Edit summary** on the Review tab lets a
person write or correct a change's summary, including its migration kind and
limitations, and each audience's relevance, headline, and narrative. This works whether
or not the AI wrote one, and the AI never replaces what a person chose. The form shows the
active audiences only, and saving it keeps a retired audience's narrative as it was. Through the API,
each audience's narrative is `{"relevance": "NONE" | "BRIEF" | "FULL", "headline", "body"}`
or, as callers written before relevance existed send, a plain string, which is a full
narrative without a headline. A full narrative with neither headline nor body is not
kept, since it says no more than having none; an unknown relevance returns
`400 malformed_request`. A request that names no `migrationKind`, as callers written before it
existed send, records `UNSPECIFIED` for a step and `NONE` without one; a kind that
does not match the step (`NONE` with a step, any other without) returns
`400 validation_failed`. A narrative for a retired audience that the request leaves out is
kept. The change records who wrote it, and the
notes of an approved release that still follow their template are rendered
again. Notes reflect the changes at approval: to pick up a classification
corrected later in the Change Inbox, return the release to draft and approve it
again. See [ADR-0010](adr/0010-release-review-lifecycle.md) and
[ADR-0011](adr/0011-audience-release-notes.md).

![Editing a change's summary: what changed, why, technical detail, migration step and kind, limitations, and for the first two audiences their relevance, headline and narrative; the form goes on](assets/release-notes/rn-13-edit-summary.webp)

REST clients use the same rules:

```text
GET    /api/projects/{projectId}/releases
POST   /api/projects/{projectId}/releases                                {"version", "summary", "plannedReleaseAt",
                                                                          "upgradeGuideUrl", "previousReleaseId"}
GET    /api/projects/{projectId}/releases/{releaseId}
PUT    /api/projects/{projectId}/releases/{releaseId}                    {"version", "summary", "upgradeGuideUrl", "previousReleaseId",
                                                                          "retranslationCharacters"}
DELETE /api/projects/{projectId}/releases/{releaseId}
PUT    /api/projects/{projectId}/releases/{releaseId}/schedule           {"plannedReleaseAt"} (null clears it)
GET    /api/projects/{projectId}/releases/{releaseId}/available-changes
POST   /api/projects/{projectId}/releases/{releaseId}/changes            {"changeIds": [...]} or {"allAvailable": true}
DELETE /api/projects/{projectId}/releases/{releaseId}/changes/{changeId} (remove, or reject during review)
POST   /api/projects/{projectId}/releases/{releaseId}/request-review
PUT    /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision
                                                                         {"action": "APPROVE" | "EDIT", "category", "breaking", "security", "note"}
POST   /api/projects/{projectId}/releases/{releaseId}/approve
POST   /api/projects/{projectId}/releases/{releaseId}/return-to-draft
POST   /api/projects/{projectId}/releases/{releaseId}/publish
POST   /api/projects/{projectId}/releases/{releaseId}/translations/retry
PUT    /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/summary
                                                                         {"whatChanged", "whyChanged", "technicalDetail", "migrationStep",
                                                                          "migrationKind", "limitations",
                                                                          "narratives": {"<code>": {"relevance", "headline", "body"} or "..."}}
GET    /api/projects/{projectId}/releases/{releaseId}/note-previews
GET    /api/projects/{projectId}/releases/{releaseId}/notes
PUT    /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}     {"content"}
GET    /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/download
GET    /api/projects/{projectId}/release-assignments
```

`plannedReleaseAt` is an ISO-8601 instant such as `2026-10-01T09:00:00Z`; a
value without an offset is read as UTC. A create request that leaves
`previousReleaseId` out follows the most recently published release, and an update that
leaves `upgradeGuideUrl` or `previousReleaseId` out keeps it; an explicit `null` clears
either. A decision that leaves `security` out confirms the change's current flag, as
callers written before it do; `APPROVE` must otherwise send the flag the change has.
A release returns `upgradeGuideUrl`, `previousReleaseId`, `previousVersion`, its `changes`, its
`decisions` (`changeId`, `action`, `reviewerName`, `note`, `decidedAt`),
`reviewedCount`, `plannedReleaseAt`, `approvedAt`, `approverName`, `summaryChange` and
`upgradeGuideChange` (each `null`, or the `name` and time `at` of the last change after
approval), and its
`notes` (`id`, `audienceCode`, `audienceName`, `language`, `content`,
`autoRerender`, `lastEditorName`, `lastEditedAt`, `updatedAt`, `translationStatus`:
`READY`, `PENDING`, or `FAILED`, and `glossaryStatus`: `NONE`, `PENDING`, `APPLIED`, or
`NOT_APPLIED` with a `glossaryReason`, `glossaryTexts` and `glossaryTextsWithoutGlossary`, and
`foreignWords`, the [words that may not be Vietnamese](#words-that-may-not-be-vietnamese), or
`null` when not checked), and
`glossaries`: one entry per note language whose pair has a [glossary](#glossary), with its
`language`, `status`, `reason`, `texts`, and `textsWithoutGlossary`. The two counts are the texts
behind the note and those translated without the glossary, and null when not counted, before
V44 or while a translation waits. `NONE` means the text claims no glossary: its language pair has
none, or a person wrote it. A note edited by hand, or a revision written by hand, is `NONE` even
when the text it started from was translated with the glossary. That status says nothing about
those translations. The
download is `text/markdown`, named
`<version>-<audience code>-<language>.md`.
`release-assignments` lists which release, by ID, version, and status, each
of the Project's changes belongs to. Errors:

| Situation | Response |
| --- | --- |
| The operation does not fit the release's status | `409 release_status_conflict` |
| Review requested or approval attempted with no changes | `409 release_empty` |
| Approval attempted before every change has a decision | `409 release_review_incomplete` |
| Approval attempted while a change with a title of fewer than three words has no summary a person wrote, and too little description for the AI's; `detail` names them | `409 change_summary_required` |
| `APPROVE` sent with a classification other than the change's current one, security flag included | `409 classification_changed` |
| An upgrade guide that is not an absolute `http://` or `https://` address, has a user name or password, or is over 2,000 characters | `400 invalid_upgrade_guide_url` |
| A previous release that is not a published release of this Project | `400 invalid_previous_release` |
| `unknown` or an unsupported category in a decision | `400 invalid_change_review` |
| `APPROVE` of an Unknown change, whatever category it names: approving keeps the current classification, so an Unknown change takes `EDIT` with a category | `400 invalid_change_review` |
| An unreadable or past planned release time | `400 invalid_release_schedule` |
| A change still processing or already in another release | `409 change_not_releasable` |
| A change excluded from releases | `409 change_excluded` |
| The version is already used in this Project | `409 release_version_taken` |
| A summary or note edit outside the allowed status, or a change of the version or previous release outside a draft | `409 release_status_conflict` |
| An edit of an approved release that would translate more than its new summary, without the count it costs or with one that is no longer current | `409 release_edit_retranslates` |
| An audience template that cannot render at approval | `409 release_note_render_failed` |
| Publishing an approved release that has no notes | `409 release_notes_missing` |
| Publishing while a note is still translating or could not be translated | `409 translations_not_ready` |
| An empty summary or note, or a field over its limit | `400 validation_failed` |
| An unknown or foreign change | `404 change_not_found` |
| An unknown or foreign release | `404 release_not_found` |
| An unknown note of this release | `404 release_note_not_found` |

### Before publishing

Above **Publish release**, an approved release lists actions of enabled publication rules
that would skip a note or fail, and the actions such a failure keeps from running. Each rule
lists its affected actions in order, with the audience, language, and reason. A skip lets the
run continue. A missing note stops the rule there: every action after it, even one that would
have delivered, is listed as won't run. When the release is published, that rule's run ends as
failed and leaves those actions pending without attempting them. Retrying the run sends the
failed action again, still without a note, because a run keeps the notes it took when it was
created; the actions after it run only once it succeeds or is skipped. To have them delivered,
an administrator can open the rule and edit it before publishing: remove the failing action,
or choose an audience and language the release has a note for. The warnings themselves do not
block publication.

![Before publishing, the approved release lists each rule action whose note check would skip, fail or not run: R1 Announce's Slack, Email and Microsoft Teams (Operator) and Confluence (Database administrators) would skip because nothing in the release concerns their audience, with a link to edit the rule](assets/release-notes/rn-29-publication-warnings.webp)

A rule can change, an audience can retire, and a note or its changes can be reviewed before
the action runs. Refresh the page after an edit. Only rules triggered by publication appear.
Manual, scheduled, reminder, and signed-call rules can run at other times. After publication,
read the actual run for skipped or failed actions and **Where it went** for deliveries,
including the revision each destination received.

### Editing an approved release

A release's summary and upgrade guide can be corrected while it is in review or approved,
without returning it to draft: its changes, their decisions, and its approval stay as they
are. On the release's page, change them under **Release details** and select **Save details**,
or **Save and translate again** when the page asks. The version and
the previous release name the tag, the notes, and the compare link, so they change only in a
draft; to change either, use **Return to draft**. See
[ADR-0047](adr/0047-editing-an-approved-release.md).

The summary is plain text, not Markdown: Markdown in it is shown as written, and a code
span in it is translated like the rest of the text.

Once the release is approved:

- **The release says what changed after its approval.** Under **Release details**, the page shows
  **Summary changed after approval by** a person **on** a date, and the same for the upgrade
  guide, so whoever publishes knows the approver did not see that text. A member removed
  later keeps the name recorded then. Returning to draft clears both, with the approval.
- **The notes that follow their template are rendered again** with the new text. A note a
  person edited keeps its own; the page lists each one edited before the latest change, as
  still showing the earlier summary or link, so it can be edited too.
- **The new summary is translated before the release can be published.** Saving never calls
  DeepL: the summary's translation is queued, and publication waits until every note is ready
  again. Only the new summary is sent, once for each language; an upgrade guide is not
  translated, so changing it sends nothing.
- **If the Project context or a glossary changed since the approval,** rendering the notes
  again translates every text of the release under the new context and glossary, as editing a
  change's summary does. The page then holds the edit and says how many characters it would
  send to DeepL. For each language, a text shared by several changes, fields, or the release
  summary counts once under the same context and glossary version. Saving again confirms it.
  Without a translation provider nothing is sent and nothing is held.

![An approved release whose summary and upgrade guide were changed after approval: the form, the help, and who changed each and when; the approval stays](assets/release-notes/rn-31-edited-after-approval.webp)

REST clients send the same `PUT …/releases/{releaseId}` as for a draft, with the version and
previous release left out or unchanged. An edit held for its translation returns
`409 release_edit_retranslates` with `characters`, the current count, and `languages`; send it
again with `"retranslationCharacters"` set to that count. A count that no longer matches,
because something changed meanwhile, returns the same answer with the new count. Nothing is
saved until the count matches.

A note's `updatedAt` is when its text last changed once ready: while its language is being
translated, or after a translation failed, a note may show its changes' text untranslated, and
its `updatedAt` stays as it was. `lastEditedAt` is when a person last edited it, or `null` for
a note nobody edited. A note a person edited before Flyway `V42` on a release already
published has no `lastEditedAt`.

## Publishing

On an approved release's page, open **Publish release**. Publishing freezes
every audience's note, together with who published the release and when. The
page then becomes read-only. It shows who approved and published the release,
and offers one tab per audience and language with the rendered note, its
Markdown, a **Copy** button, and a **Download** link for GitHub Releases or a
changelog. Downloaded files are named `<version>-<audience>-<language>.md`.

![Publishing approved v1.3.0: it becomes Published, an immutable snapshot whose glossary went with every translation, and the Contributor note downloads as Markdown](assets/release-notes/rn-9-publish.webp)

A published release cannot be edited, scheduled, reviewed, discarded,
unpublished, or changed in content, and its notes as published never change. Its changes
can still be corrected in the Change Inbox, but the published notes keep what was
published; an administrator corrects a note by adding a revision
([Correcting a published note](#correcting-a-published-note)). PostgreSQL triggers enforce this even for direct SQL. See [ADR-0005](adr/0005-immutable-release-note-snapshots.md) and
[ADR-0011](adr/0011-audience-release-notes.md).

REST clients call `POST /api/projects/{projectId}/releases/{releaseId}/publish`.
It returns the release with `status`, `publishedAt`, `publisherName`, and
`notes`. Until publication, `preview` groups the release's current changes into the
note's sections; after it, `preview` is empty and the notes are in `notes`. `markdown` is
null, except for a release published before Flyway `V13`. Publishing a release that is not
approved returns `409 release_status_conflict`; any operation on a published
release returns `409 release_published`.

### Correcting a published note

A published note is never changed in place. An administrator corrects one by adding a
revision: the note as published stays revision 1, and each correction is the next number,
with its reason, the corrector's name as it was then, and the time
([ADR-0046](adr/0046-correcting-a-published-note.md)).

On the published release, open the note's tab and choose **Correct this note**. The page
starts from the note's latest revision. Edit its Markdown, write the reason in the note's
own language (at most 500 characters; it is kept with the revision and starts the reason a
correction run gives, which is what a corrected destination shows), and
choose **Show the difference**. **Save as revision 3**, or whichever number is next, appears
only once the difference is shown, and saving is refused if the text changed after that.
A retired audience's note is corrected the same way.

![Correcting a published note by hand: the 'verify' headline gains its articles, the reason, and the difference from revision 1 with one line removed and one added](assets/release-notes/rn-25-correct-this-note.webp)

**Render again** fills the editor with the note as today's writer renders it: its own
template and footer as they were at approval, the release's changes as they read now, and,
for a translated note, the translations the release was published with, with placeholders,
lowercase hyphenated identifiers, dotted names, and code spans written as their source writes them
([ADR-0040](adr/0040-translation-placeholders.md)). Nothing is sent to DeepL or to the AI.
The difference from the latest revision is shown at once. Saved unchanged, the text is
recorded as rendered again and claims the glossary only as those translations used it; any
edit makes it a correction by hand. A text whose translation the release was not published
with, such as a summary rewritten since, stays untranslated. The preview marks each missing
field and counts the characters of each distinct missing text once per translation. A note
with missing translations can be corrected by hand, or translated again. A note a person
wrote, before publication or in a later correction, and a retired audience's note, are
corrected by hand only.

![Rendering a published note again: the notice that this is the note rendered again by today's writer, the corrected Markdown, the reason, and the start of the difference from revision 1, where "dbvault-CLI" becomes "dbvault-cli"](assets/release-notes/rn-24-render-again.webp)

**Translate again** is the same rendering, with each text the note uses (the changes' summary
fields, the release summary, and this audience's headlines and narratives) looked up under the
Project context and the language pair's glossary as they are today, instead of as the release
was published with them. It is how a glossary change or a new Project context reaches a
published note. With neither changed since publication, every text is answered from the cache
and nothing is sent, but the preview is the text **Render again** would show, which is not always
the text as it was saved: ADR-0040's repairs apply, so the text can differ from the published one, for example in an
identifier's letter case. Otherwise the page counts the texts with no
answer and the characters sending them costs, and **Send to DeepL** sends only those, through
the translation queue, as ordinary translation jobs: the glossary sync, bounded retries, and a
`456` stop are as at approval. The page says how many texts are waiting; choose **Translate
again** once they are done. A failed translation offers **Retry the translation** with its own
count. A finished translation writes nothing to the note: saving the preview unchanged records
a revision translated again, which claims the glossary only when every translation behind it
used the version it asked for, and a preview with a missing text cannot be saved as translated
again: the page offers no save for it, rendered or translated, until it is edited by hand. A
note is never translated into a language it does not already have. Translating again is refused
for a note a person wrote, a retired audience, a language the Organization no longer writes, and
when no translation provider is configured. No AI request is made.

![The Correct the Contributor note in vi page after Translate again: 81 texts have no translation under today's glossary, and sending them to DeepL costs 12,530 characters](assets/release-notes/rn-35-translate-again.webp)

Once saved, the latest revision is the note wherever a note is read without a number: its
tab, **Copy**, **Download**, and what a new automation run delivers. Saving delivers
nothing, so each destination keeps what it last received. Under each note, **Revisions**
lists every revision, newest first, with how its text was made, when, by whom, its reason,
its difference from the one before, its Markdown, and a download named
`<version>-<audience>-<language>.r<n>.md`. **Where it went** lists each automation action
that delivered the note, with the revision it carried, and marks one **Behind** when the
note has been corrected since. Beside a destination the rule's correction form would offer, an
administrator's **Deliver the correction** opens that form
([Delivering a correction](automation.md#delivering-a-correction)); beside any other, the page
gives the form's reason, and beside a Zendesk article it says **Correct it in Zendesk**, linked to
the article, with the download of the latest revision to correct it from.
A revision is never changed or removed; only a newer one
supersedes it. Every member reads revisions; only administrators correct.

![A note's revisions, newest first (by hand, rendered again, as published), each with its reason and difference, and where it went: the public changelog at revision 3, Zendesk behind at revision 1 with Correct it in Zendesk](assets/release-notes/rn-26-note-revisions.webp)

REST clients call `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions`
with `{"corrects", "content", "reason"}`, where `corrects` is the number of the revision being
corrected, and get `201` with the new revision. To render again, they read
`GET …/notes/{noteId}/correction-preview?origin=RENDERED`, which answers `content`,
`previewHash`, `changed`, `missingTexts`, `missingCharacters`, and the preview's own
`foreignWords`, which the revision keeps, and save it with
`{"origin": "RENDERED", "corrects", "previewHash", "reason"}`. Rendering again is refused for
a note a person wrote with `409 release_note_manual` and for a retired audience with
`409 audience_retired`; saving a preview that rendering no longer gives with
`409 release_note_preview_changed`, and one with untranslated texts with
`409 release_note_render_incomplete`. To translate again, they read
`GET …/correction-preview?origin=TRANSLATED`, which adds `characters`, what sending the missing
texts costs now, and `translation`: `NONE` when nothing has been sent for them, `PENDING` while
a translation waits, `FAILED` when one failed, and `READY` when every text has an answer. They
send the missing texts with `POST …/notes/{noteId}/translations` and `{"characters": n}`, the
count they were shown, and get `202` with `characters`, `missingTexts`, and `translation`; a
count that has grown since is refused with `409 release_note_translation_grown` and the current
`characters`, and a smaller one goes ahead. They save the preview with
`{"origin": "TRANSLATED", "corrects", "previewHash", "reason"}`. Translating again is refused
like rendering again, and also for a language the Organization no longer writes with
`409 release_note_language_not_written` and without a translation provider with
`409 release_note_translation_unavailable`. Any other `origin` in the preview is
`400 release_note_correction_origin_invalid`. A revision that is no longer the latest is
refused with `409 release_note_revision_stale`, text identical to the latest with
`409 release_note_correction_unchanged`, a note of a release that is not published with
`409 release_status_conflict`, and a member with `403`.
`GET …/notes/{noteId}/download?revision={n}` downloads one revision; a number the note does
not have is `404 release_note_not_found`, and anything but a positive whole number is
`400 release_note_revision_invalid`.
