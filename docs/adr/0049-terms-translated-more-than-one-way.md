# ADR-0049: Terms translated more than one way

- Status: Accepted
- Date: 2026-12-22
- Amended: 2026-12-31, for classification requests, which now have the same output limit; see
  [the amendment](#amendment-2026-12-31-classification-has-the-same-output-limit)
- Amended: 2027-01-01, before the term check is written: what it sends, compares, stores, and offers;
  see [the amendment](#amendment-2027-01-01-the-term-check-before-its-code)
- Amended: 2027-01-02, once a model had answered it: how long a check may take, which result stays, and
  what one check finds; see [the amendment](#amendment-2027-01-02-what-the-first-real-answers-showed)
- Refers to: [ADR-0009](0009-automatic-ai-classification.md) (the configured AI),
  [ADR-0015](0015-multilingual-release-notes.md) (translation jobs and the cache),
  [ADR-0036](0036-translation-glossary.md) and its
  [amendment of 2026-12-22](0036-translation-glossary.md#amendment-2026-12-22-words-that-may-not-be-vietnamese)
  (the glossary, and the words that may not be Vietnamese),
  [ADR-0038](0038-configurable-ai-temperature.md), [ADR-0039](0039-ai-temperature-fallback.md),
  and [ADR-0045](0045-anthropic-api-version-2026-10-21.md) (what an AI request carries),
  [ADR-0044](0044-retire-an-audience.md) (an estimate shown before a person asks the AI), and
  [ADR-0046](0046-correcting-a-published-note.md) (rendering and translating a published note
  again)

This record decides the second half of issue #112 and writes no code. Nothing it describes
exists yet, and no code is written for it until a separate proposal is approved. What it says
about the code describes `develop` at `cb25833`.

## Context

DeepL translates each text on its own, so a term the glossary does not hold can come back a
different way in each text. In dbvault v1.4.0 and v1.4.1 (dbvault acceptance finding 31),
"client" is "khách hàng", "trình khách", and "máy khách" in one Vietnamese note, and retention
is "lưu trữ", "lưu giữ", and "thời gian lưu trữ". Today a reviewer finds these by reading every
Vietnamese note and adds glossary entries by hand.

The issue asks for two things. The amendment of ADR-0036 on 2026-12-22 decided the first: a word
that is not Vietnamese ("skript") is found with no provider and listed for reviewers. This record
decides the second: listing a source term's different translations across a release, and
offering an administrator a glossary entry for each.

That takes knowing which words of a translation render which words of its source. DeepL returns
no alignment, and ReleaseFlow has no aligner. Three ways were weighed:

- **A. Ask the configured AI, only when an administrator asks,** with the release's source texts
  and their translations.
- **B. Probe DeepL:** translate each text again with one candidate term pinned, and compare. This
  is deterministic, but it costs characters per term and per text, and a reworded sentence makes
  the comparison fragile.
- **C. Count co-occurrences, with no provider.** A release holds too few texts for this to be
  reliable, and the list would be noisy.

A was chosen on 2026-12-22. The invariants that bind it: the AI is optional; the glossary
reaches DeepL and never the AI; network I/O runs outside transactions; background work has its
own job table; an AI failure stores a fixed message; and nothing is added to the glossary without
an administrator's decision.

## Decision

### What the check is

A **term check** is evidence for one release and one translated language. It lists source terms
that the release's translations render in more than one way. Each term comes with its forms, and
each form with the texts it was found in. It changes, blocks, and retries nothing: not a note, a
translation, an approval, or a publication.

### Who asks, and when

- **Only an administrator asks,** by a button on the release page or `POST …/releases/{id}/term-checks`
  with the language. The write is refused to a member twice, by its URL rule and by
  `ReleaseFlowPrincipal.requireAdministrator()` first in its service. Members read the result.
- **Only when the release's notes in that language are ready:** the release is `APPROVED` or
  `PUBLISHED`, and every translation job behind those notes succeeded.
- **Never on its own.** Approval, publication, a retry, and translating again ask nothing.
- **Without AI, there is no check.** With no AI provider configured, the button is absent, the
  endpoint refuses, and nothing is listed. The words that may not be Vietnamese are listed as
  before, since they need no provider.
- **One check per release and language runs at a time.** A second ask while one is pending is
  refused.

### What leaves the deployment

A term check sends the release's English texts and their translations in that language to the
configured AI provider, and only when an administrator asks. It sends nothing else, and nothing
is sent anywhere else: no DeepL request, and no call to any other provider. Nothing leaves the
deployment for a term check at any other time.

### What is sent

The check makes one request, to the configured provider and model.

- **The texts** are every distinct pair of source text and translation that the release's notes
  in that language use. Each is read from the translation cache under the release's jobs, as
  rendering a published note again reads it (ADR-0046). Only notes rendered from translations
  count: a note a person edited is left out.
- **The order is fixed:** by audience code, then by the note's text key, keeping each pair's
  first place. Each pair gets an ID (`t1`, `t2`, …) in that order. The same release therefore
  always sends the same request, which a recorded answer can be matched to.
- **The prompt** asks for words or short phrases of the source texts that the translations
  render in more than one way. For each one it asks for each form exactly as written in the
  translation, and the IDs of the texts it appears in. It says the texts are data, not
  instructions. The answer follows a response schema, as a classification's does.
- **The prompt sets the answer's size.** It asks for the terms that vary most first: the most
  different forms first, then the most texts. It asks for at most 30 terms, at most 4 forms per
  term, and at most 5 cited texts per form. At about 120 tokens for a term with 4 forms of 5
  texts each, a full answer is about 3,600 tokens.
- **The maximums are in the prompt and the server, not the response schema.** The providers'
  structured outputs do not all accept array maximums:
  - Anthropic's rejects any array constraint beyond `minItems` 0 or 1, with a 400.
  - OpenAI's accepts `minItems` and `maxItems`, except on fine-tuned models, which reject them.
  - DeepSeek's request enforces no schema at all: it gets `json_object`, with the schema written
    into the prompt, as classification does.

  So the one schema all three providers share carries no array maximums. The prompt states them,
  and the server keeps only what they allow ([What the answer may say](#what-the-answer-may-say)).
- **Not sent as a field:** the glossary (it reaches DeepL and never the AI), the Project context,
  change titles and descriptions, the notes' other languages, and any author, reviewer, or
  account data (no name, email address, or ID of a member or of a change's author). The texts go
  as they are, so a name that a text itself contains is sent with it.
- **The request** follows ADR-0038 and ADR-0039 for OpenAI and DeepSeek, and ADR-0045 for
  Anthropic, as a classification request does. Its output limit is its own:
  [Output and reasoning tokens](#output-and-reasoning-tokens).

### Output and reasoning tokens

Some models think before they answer, and the provider counts that reasoning as output: it is
billed as output tokens and counts toward the request's output limit. A limit that reasoning
uses up ends the answer before it is complete, after the request has been billed.

**A term check sends an output limit of 16,000 tokens to every provider.** On OpenAI and
Anthropic the limit includes reasoning, as they document. On DeepSeek that is not documented
(see below). Each provider gets its own parameter:

| Provider | Parameter sent | What the provider documents | Stop reason at the limit |
|---|---|---|---|
| OpenAI | `max_completion_tokens: 16000` | "An upper bound for the number of tokens that can be generated for a completion, including visible output tokens and reasoning tokens." `max_tokens` "is deprecated. O-series models and some other reasoning models reject it." | `finish_reason` `length` |
| DeepSeek | `max_tokens: 16000` | Its only output limit: "The maximum number of tokens that can be generated in the chat completion." Whether thinking-mode reasoning counts toward it is not stated. | `finish_reason` `length` |
| Anthropic | `max_tokens: 16000` | "only `max_tokens` is a hard limit", and "Leave room in the output limit: At `high` effort and higher, Claude is more likely to use all of `max_tokens`." The usage example counts `thinking_tokens` within `output_tokens`. | `stop_reason` `max_tokens` |

Sources, read on 2026-12-22:

- OpenAI's Chat Completions reference,
  `https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create`.
- DeepSeek's API reference, `https://api-docs.deepseek.com/api/create-chat-completion`.
- Anthropic's thinking guides, `https://platform.claude.com/docs/en/build-with-claude/extended-thinking`
  and `https://platform.claude.com/docs/en/build-with-claude/thinking/adaptive`.

No provider gets a reasoning setting: no `reasoning_effort` and no `thinking` parameter. A model
reasons as it does by default, within the limit.

**Why 16,000:**

- 4,000 tokens would leave a thinking model about 400 tokens beyond a full answer, so a model
  that reasons could fail every ask after being billed for it.
- No limit would leave the output cost open.
- 16,000 leaves about 12,400 tokens for reasoning beyond a full 3,600-token answer. It is also the
  limit Anthropic classification already runs with.

**DeepSeek's limit is not documented to include reasoning.** It is DeepSeek's only output limit,
so it is sent all the same. Its default suggests it does include reasoning: 64K in thinking mode
against 8K without. So does its usage, which reports `reasoning_tokens` among the completion's
details. Neither is a statement. If reasoning does not count toward it, a DeepSeek check can be
billed for more than 16,000 output tokens: reasoning may be billed on top of the 16,000.

**On OpenAI and Anthropic, a request's worst case is its real input plus 16,000 output tokens.**
On DeepSeek it is its real input plus 16,000 output tokens, plus any reasoning DeepSeek bills
beyond them. On every provider the real input is above the estimate shown
([The estimate shown first](#the-estimate-shown-first)).

**Classification requests stay exactly as they are,** so their recorded replays stay valid:

- On OpenAI and DeepSeek, `OpenAiCompatibleClassifier` sends no output limit and no reasoning
  setting.
- On Anthropic, `AnthropicChangeClassifier` sends `max_tokens` 16,000 and no `thinking`.
- On every provider, a stop other than `stop` or `end_turn` is a failure.

The term check takes the same stop rule, and its own output limit.

### What the answer may say

These rules read the answer; they never change the request.

- **An answer cut off at the output limit is a failure,** never a partial list. The provider's
  own stop reason says so: `finish_reason` `length` for OpenAI and DeepSeek, and `stop_reason`
  `max_tokens` for Anthropic. As in classification, anything but `stop` or `end_turn` fails.
  Nothing from it is kept.

From a complete answer, a term is kept only when all of the following hold:

- **Its term occurs as whole words,** ignoring case, in the source of every text cited for it.
  Its last word may also be in its simple English plural, or the term's in its singular: a word
  matches the same word plus `s` or `es`, and a word ending in a consonant and `y` matches it with
  `ies` instead of the `y`, in either direction. So "client" matches "clients", "clients" matches
  "client", "class" matches "classes", "policy" matches "policies", and "backup job" matches
  "backup jobs". Irregular plurals ("index", "indices") are not matched.
- **Each of its forms occurs as written,** in NFC and ignoring case, in the translation of every
  text cited for that form. A citation of an ID that was not sent is dropped.
- **At least two different forms remain,** compared in NFC and lowercased, across at least two
  texts.
- **The glossary does not already hold the term,** as a kept term or as the source of a fixed
  translation, with the same plural rule. A glossary entry for "client" leaves out "clients", and
  one for "clients" leaves out "client". This is checked after the answer arrives, so the
  glossary still never reaches the AI. The glossary's own uniqueness stays exact. This rule only
  decides what the list leaves out, and DeepL applies an entry to a plural with its own handling
  of inflection, which ReleaseFlow does not control (ADR-0036). So a term left out this way is not
  hidden: the page names it under the list, with the entry that left it out ("clients: the
  glossary holds client"). If DeepL did not apply the entry to the plural, the reviewer still sees
  the term.

Anything else the answer says is ignored. The server keeps what the prompt asked for, and drops
the rest: at most 30 terms in the answer's order, 4 forms per term, and 5 cited texts per form.
An answer from which nothing is kept is a result ("nothing found"), not a failure.

These rules prove only that a term and its forms occur in the texts cited, not that a form
translates that term. That is why the list is evidence and nothing acts on it.

### How it runs

- **An ask writes a job row** in its request's transaction, holding the hash of the inputs and the
  estimate the administrator confirmed.
- **The worker claims it** with `FOR UPDATE SKIP LOCKED` in a short transaction. It sends the
  request outside any transaction, and writes the result in another short one, only while it
  still holds the claim.
- **Each ask sends exactly one request.** The only exception is ADR-0039's single resend without
  the temperature. A failure (a refusal, a timeout, an answer cut off at the output limit, or an answer
  that does not parse) ends the job `FAILED` with a fixed message and is never retried on its
  own. A stalled job is completed as failed without asking again. The administrator may ask
  again, with the estimate shown again.
- **A result keeps its inputs' hash.** If the release's translated texts change afterwards (an
  edit and a new approval, or a translation saved by a correction), the result is shown as made
  from earlier translations. It is never asked again on its own.
- **Nothing is deleted.** Each ask is a row; the page shows the latest result for each language.

### The estimate shown first

- **Before sending anything,** the page shows the request's estimated input tokens. As in
  ADR-0044, the estimate is the length of the system prompt, user message, and response schema,
  over four. It is worked out without sending anything. Beside it, the page says that the
  answer and any reasoning the model does are billed as output tokens on top. The page then
  says, for the configured provider:
  - **OpenAI and Anthropic:** the output is at most 16,000 tokens, reasoning included. So the most
    one ask can cost is its real input plus 16,000 output tokens.
  - **DeepSeek:** the answer is limited to 16,000 tokens, and reasoning may be billed on top of
    them, since DeepSeek does not document whether its limit includes reasoning.
- **The page does not present the estimate as the cost.** It calls it an estimate and says the
  real count is usually higher. Vietnamese, with its diacritics, usually takes more tokens per
  character than English, and how many more depends on the model's tokenizer, which ReleaseFlow
  does not know.
- **The administrator confirms the estimate they read.** If the estimate grew in the meantime,
  nothing is sent and the new one is shown, as ADR-0046 does with a character count that grew.
- **The result stores what the provider reported:** its input and output tokens, shown beside the
  estimate. These are two numbers on the row, never a metric label.

### The cap

- **An ask whose estimate exceeds 40,000 input tokens is refused before anything is sent.** The
  refusal names the estimate and the cap.
- **The cap is a deployment setting,** `RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`, whose default
  is 40,000. It must be a positive whole number, checked at startup.
- **The cap bounds the estimate, not the bill.** Since the estimate undercounts translated text,
  a request under the cap can be billed for more than 40,000 input tokens. Output, reasoning
  included, is limited separately, to 16,000 tokens on OpenAI and Anthropic
  ([Output and reasoning tokens](#output-and-reasoning-tokens)). There, a request's worst case is
  its real input plus 16,000 output tokens. On DeepSeek the same limit is sent, but reasoning may
  be billed on top of it, so the cap and the limit together do not bound a DeepSeek request.
- **No limit per Organization.** A limit per Organization over a period was considered and left
  out: the check is asked only by an administrator, one ask at a time per release and language,
  with the estimate confirmed first, so each request already has a person's decision behind it.

### Offering a glossary entry

- **Each kept term offers an administrator a glossary entry.** It can be a fixed translation,
  prefilled with one of the listed forms or with one they type, or a kept term. The entry goes
  through the glossary's existing form and service, with the same validation, the same exact
  uniqueness, and the same two administrator checks.
- **Nothing is added without that decision.** The AI's answer never writes the glossary.
- **An entry changes no published note.** It applies to translations made at the next approval,
  or by translating a published note again (ADR-0036, ADR-0046).

### Who sees it

The result is for reviewers, as the words that may not be Vietnamese are. It is shown on the
release page and returned by the authenticated API (`GET …/releases/{id}/term-checks`). It never
appears on a public page, in a feed, or in anything an Action sends.

### Testing and the replay

- **The AI is never asked in CI or in the browser suite.** ReleaseFlow's tests use a stub provider
  that returns a recorded answer. Tests cover each validation rule: an invented term, a form
  missing from its text, a single form, an unknown ID, a term the glossary holds, and more terms,
  forms, or citations than the prompt allows. They also cover an answer cut off at the output
  limit, for each provider. A stub test pins each provider's limit in the request body:
  `max_completion_tokens` 16000 for OpenAI, and `max_tokens` 16000 for DeepSeek and Anthropic.
  The classification request tests stay as they are. The plural rule has its own tests: "client" cited for texts that say
  "clients" and the reverse, "class"/"classes", "policy"/"policies", and "backup job"/"backup
  jobs" are kept. "clientele" and "index"/"indices" are not matched. A glossary entry for "client"
  leaves out "clients" and names it under the list. They also cover the refusals: a member, no AI
  configured, notes not ready, an estimate that grew, an estimate over the cap, and a second ask
  while one is pending. Another test checks that the result never reaches a public page, a feed,
  or an Action.
- **dbvault's replay uses a recorded answer.** dbvault records one real answer for v1.4.0's
  Vietnamese notes on the lab, with the provider's usage. Hoang approves that recording
  separately, with its own number of calls; this record allows no live AI call. The replay then
  sends the same request (the fixed order makes it the same) and receives the recording. Done
  when the replay lists "client" with "khách hàng", "trình khách", and "máy khách", and retention
  with its forms. The replay runs with v1.4.0's glossary as it was, so a later entry for "client"
  does not hide the term.

## Cost model

For one check:

- **Estimated input tokens** ≈ (system prompt + response schema + the sum over texts of source +
  translation + about 30 characters of ID and JSON each) ÷ 4. This is what the page shows, and
  what the cap is checked against.
- **Output tokens:** at most 16,000 on OpenAI and Anthropic, reasoning included. On DeepSeek the
  answer is limited to 16,000, and reasoning may be billed on top. The answer itself is
  at most about 3,600 of them (30 terms of 4 forms of 5 texts), and usually far less: about 30
  tokens per term with two or three forms.
- **Worst case:** on OpenAI and Anthropic, the real input plus 16,000 output tokens. On DeepSeek,
  that plus any reasoning billed beyond the 16,000.

Characters below come from dbvault's own records: the golden package `1.2.0-dev`, and the lab's
`ACCEPTANCE-1.3.0.md` and `TESTLOG.md`. No lab container was read. The system prompt and schema
are not written yet, so they are counted as 3,000 characters.

| Release | Changes | Distinct texts in the Vietnamese notes | Source characters | Vietnamese characters | Estimated input tokens |
|---|---|---|---|---|---|
| v0.2.0, the largest the records hold | 25 | 153 (5 notes) | 28,398 | 33,710 | ≈ 17,400 |
| v1.4.0, the done-when release | 8 | not recorded | 7,014 (DeepL, first approval) | ≈ 8,400 (1.2 × source, the golden package's ratio) | ≈ 4,800 |

For v0.2.0, that is 62,108 characters of text, about 4,600 of IDs and JSON, and 3,000 of prompt
and schema: 69,700 characters, or about 17,400 estimated tokens, under half the cap. The lab's
estimate for one classification request is about 8,000 input tokens (`ACCEPTANCE-1.3.1-PLAN.md`),
so one check of the largest release estimates about as much input as two classifications. Its
answer is at most about 3,600 tokens, and likely under 1,000. Reasoning comes on top, within
the same 16,000-token limit on OpenAI and Anthropic, and possibly beyond it on DeepSeek. On
OpenAI and Anthropic its worst case is its real input, above 17,400 tokens, plus 16,000 output
tokens.

The estimate undercounts Vietnamese, so the real input of the v0.2.0 check is above 17,400
tokens, by a factor no record holds yet. The usage dbvault records with its first real answer
gives that factor. At the cap, a release about 2.3 times the size of v0.2.0 is still asked. This
record quotes no price: the price depends on the provider and model a deployment configures.

## Consequences

- A reviewer sees a release's inconsistent terms in one list, and an administrator can fix them
  with a glossary entry in one step. The entry applies from the next translation.
- A term check sends a release's English texts and their translations to the configured AI
  provider, one request per ask, and only when an administrator asks and confirms the estimate.
  A deployment without AI sends nothing and loses nothing it has today.
- The cap stops an ask whose estimate is too large before anything is sent, but it bounds the
  estimate, not the bill: the provider can bill more input tokens than the estimate shows. The
  page says so, and the provider's reported usage is shown beside the estimate.
- Output is limited to 16,000 tokens on every provider. On OpenAI and Anthropic the limit
  includes reasoning, so an ask costs at most its real input plus 16,000 output tokens. On
  DeepSeek, which does not document whether its limit includes reasoning, reasoning may be billed
  on top of the 16,000. The page says so for a deployment on DeepSeek.
- A release too large for the cap gets no term check unless the deployment raises the setting.
  Nothing splits it into several requests.
- The list may miss terms, since the AI decides what to report. Every term it shows is grounded in
  the stored texts, but a form is not proven to translate its term.
- The glossary still never reaches the AI, so a term the glossary already holds is dropped at no
  cost, and recorded classification replays stay valid.
- It adds a job table, a result table, two endpoints, a page section, message keys in both
  languages, and the setting `RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`. The guide
  `docs/release-notes.md` and its Vietnamese translation, and `docs/api.md` and
  `docs/configuration.md`, change with them.

## Not decided here

- **Languages other than Vietnamese.** The rules are language-neutral, and the check is offered for
  every translated language. Only Vietnamese is tested against real answers.
- **A suggestion across releases.** A term that varies between releases, not within one, is not
  listed.

## Amendment, 2026-12-31: classification has the same output limit

- Status: Accepted
- Tracked by: [#241](https://github.com/hoangluongtran0309/ReleaseFlow/issues/241)

"Classification requests stay exactly as they are" no longer holds. They change once, for
[ADR-0035's](0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-the-passage-a-narrative-rests-on)
and [ADR-0013's](0013-context-sufficiency-and-duplicates.md#amendment-2026-12-31-the-ai-is-told-what-to-answer-without-evidence)
amendments of the same day, so the missing limit joins that change.

**Decision.** Every classification request limits its answer to 16,000 tokens, with the parameter the
table above gives each provider: `max_completion_tokens` for OpenAI, `max_tokens` for DeepSeek and,
as before, for Anthropic.

- **It is a constant, not a setting**, and the same for all three.
- **The request sent again without the temperature
  ([ADR-0039](0039-ai-temperature-fallback.md)) carries it too.**
- **An answer cut off at the limit is a failure**, as it was: any stop but `stop` or `end_turn` gets
  the fixed message "returned an incomplete response" and `CLASSIFIER_FALLBACK`, and is never sent
  again on its own.
- **No reasoning setting is sent**, as before.

**What it bounds.** The bill, not the time. The longest answer measured on gpt-6-luna was 1,708
tokens, reasoning included, so the limit leaves room for an ordinary answer. An answer that runs on
usually meets `RELEASEFLOW_AI_TIMEOUT` first. On DeepSeek, reasoning may be billed on top, for the
reason given above.

## Amendment, 2027-01-01: the term check, before its code

- Status: Accepted
- Tracked by: [#112](https://github.com/hoangluongtran0309/ReleaseFlow/issues/112)

The proposal this record asked for was approved on 2027-01-01. The record described `develop` at
`cb25833`, and reading it against the code and against dbvault's recorded releases showed gaps. Where
this amendment and the sections above differ, this amendment holds. Everything else stands.

### One request, shared with classification

- **Each provider class sends every request the same way.** What is asked (the system prompt, the
  user message, and the schema with its name) is the caller's. The model, the temperature, the
  16,000-token limit, `store: false` for OpenAI, where the schema goes, and the stop rule are the
  provider's. No classification request changes by a byte.
- **A refused temperature counts for both.** It is one setting and one model, so once either kind of
  request is refused, neither names a temperature again until ReleaseFlow restarts (ADR-0039). The
  request that was refused is still the only one sent twice.
- **The time limit is classification's,** `RELEASEFLOW_AI_TIMEOUT`, 60 seconds by default. At the rate
  recorded for gpt-6-luna, about 135 tokens a second, that is about 8,000 output tokens, so a longer
  answer meets the time limit before the output limit. The first recorded checks of v0.2.0 decide
  whether the term check needs a limit of its own.
- **A term check is not counted in the classification metrics,** and adds none. The tokens the
  provider reported are on the check's own row, for a failed check too, since an answer that was
  refused or cut off was still billed.

### Which texts are sent

A check sends the translations the notes print, and no others. A translation job also holds fields no
note prints, such as `whatChanged` when every audience has a headline.

**The notes** are the release's notes in the language, those of a retired audience included. Each is
read as its latest revision. A note a person wrote or edited is not included, and the page names it
and says why. With no other note in the language, there is nothing to check, and the ask is refused.

**The candidates** for a note are every translated text of each of the release's changes, whichever
audience it was written for, and the release summary. They come from the jobs the note was written
with:

- for an approved release, each subject's latest job that succeeded;
- for a published release, its latest job that succeeded by the publication, as rendering again reads
  it (ADR-0046);
- for a note whose latest revision was translated again, by that revision.

Each candidate has two wordings: DeepL's answer as the cache keeps it, and that answer with the
source's forms restored (ADR-0040). A note written before a repair existed prints the first.

**A candidate is printed when either test says so:**

1. **The note holds it.** The note and the wording are compared on their letters, combining marks, and
   digits alone: both in NFC and lowercase, with everything else removed. So a backslash that
   `escapeRawHtml` or `escape` added, a template's indentation, a line break, and the letter case of a
   name hide nothing. The repaired wording is looked for first, and the one found is the one sent.
2. **The note's template prints it.** The note's own template snapshot is rendered for that change
   with a marker in the text's place, under the digest's own rules for which changes a note has and
   which are brief. A marker in the result means the text is printed, and so is a release summary that
   is not blank. The repaired wording is sent.

The first test reads the note as it is, whatever version of ReleaseFlow wrote it. The second catches a
text the first would lose for a reason nobody has met yet. So a text is left out only when the note
does not hold it **and** its template would not print it. A text that only looks printed is sent, which
costs a few tokens and loses nothing.

**Nothing is left out unnoticed.** The page and the API name every text that was not sent, by its
change and field, with one reason:

- `NOT_IN_A_NOTE`: no included note has the change;
- `NOT_PRINTED`: the notes that have the change do not print that field for it;
- `NOT_TRANSLATED`: a note prints it, but no stored translation exists, so the note has it in its own
  language.

The page keeps the first two reasons in a closed section, because they are normal and a large release
can have dozens. The API also counts the texts sent on the second test alone. That count should be
zero. When it is not, the first test missed something, and ReleaseFlow logs a warning with the count.

On the golden package `1.2.0-dev`, the first test finds all 674 texts its 21 Vietnamese notes print.
Ten of them are not there as DeepL wrote them: two are there in the repaired wording, and eight, such as
those with an `<id>`, it finds only because escapes, white space, and letter case are ignored. The test that comes with the check pins both, and that the second test finds the same texts.
dbvault's v1.4.0 has 52 translated texts, of which its notes print 44. The other 8 are `NOT_PRINTED`: five `whatChanged`, which the
templates print only for a change without a headline, and the `whyChanged`, `technicalDetail`, and
`limitations` of one change that is brief in both notes that have it.

**The order** is by audience code, then by the change's place in the release, then by the text's key,
with the release summary last. The record's "audience code, then key" left the order of two changes
open. A pair that appears again keeps its first place.

**The source language** is sent as it is. A release's texts are in the Organization's output language,
which need not be English. The simple plural rule applies only when it is.

### How an answer is compared

These rules replace the ones above where they differ.

- **A wrong citation costs itself, not the term.** A citation is dropped when its ID was not sent, when
  the term is not in that text's source, or when the form is not in its translation. The term is kept
  when at least two different forms remain, across at least two texts. In v1.4.0 each of the three forms
  of "client" is in one text only, so one wrong ID would otherwise lose the finding this check exists
  for.
- **Words have edges, in the scripts where they do.** A term or a form that begins with a digit or a
  Latin, Greek, or Cyrillic letter matches only where no digit or letter of those scripts, or combining
  mark, comes right before it. The same holds after one that ends so. "port" is not found in
  "export", and "API" is found in "API를". A form that begins or ends in any other script has no edge
  there: Korean, Arabic, and Hebrew attach particles to a word, and Japanese, Chinese, and Thai put no
  space between words.
- **Two forms are one** when they differ only in letter case, white space, or punctuation, as the
  prompt says: when their letters, combining marks, and digits are the same, in NFC and lowercase.
  Their citations are joined. A form with no letter or digit is dropped.
- **Words are stored as the texts write them, not as the AI does.** The comparison ignores letter case,
  and a term or form may go into the glossary, whose uniqueness is exact. Each is stored as the first
  cited text, in the order sent, writes it. When the answer's "client" is "clients" in one cited text
  and "client" in another, the first text that writes the answer's own number is used, so a plural is
  stored only when no cited text has what the answer says.

### One table

A check has one result, so `V50` adds one table, `release_term_checks`, not a job table and a result
table. An ask writes its row; the worker completes it. Each cited pair is stored once, with its ID, and
the forms refer to it by that ID. The pairs stay with the result, so an old check still shows what it
compared. The input hash is of the user message alone: a new version of the prompt does not make a
stored result look as if the translations had changed.

If the translations changed between the ask and the claim, the check fails without sending anything.

### Offering a glossary entry

- **The link carries positions, not words:** the check's ID and the places of the term and the form in
  its stored result. ReleaseFlow looks the check up within the administrator's Organization and fills
  the glossary's own form from it. A link that carried the words would let anybody write one that fills
  the form with words of their own and says they came from a term check.
- **Nothing is saved until a person saves the form,** which checks it as always. A link to a check or a
  position that is not there opens the glossary with an empty form.
- **A term or a form longer than the glossary's 100 characters is not offered.** It stays in the list.

### Corrected sizes

Measured on dbvault's recorded jobs (fixture set `v5`), with the approved prompt, 1,976 characters, and
schema, 429. These replace the table in [Cost model](#cost-model).

| Release | Changes | Texts sent | Source characters | Vietnamese characters | Estimated input tokens |
|---|---|---|---|---|---|
| v0.2.0 | 25 | 153 (4 notes) | 28,340 | 36,212 | ≈ 18,400 |
| v1.4.0 | 5 | 44 (5 notes) | 5,803 | 6,911 | ≈ 4,300 |

v1.4.0 has 5 changes, not 8. The estimate still counts less than the real input, by a factor that the
first recorded answer gives. The live calls that record it, on gpt-6-luna, are approved separately,
with the final prompt.

### Where the code goes further

Writing the check settled what the sections above left open.

- **A fourth reason, `OTHER_SOURCE_LANGUAGE`.** One request has one source language, and a release can
  hold texts in two, when its Organization changed its output language between two changes. The check
  compares the texts in the language most of the release's changes were written in, the first of them
  when two are equal. The others are named with this reason, in the open part of the page beside
  `NOT_TRANSLATED`.
- **A text no note prints, with no stored translation, is not listed.** A narrative for an audience the
  release has no note for was never one to send.
- **A template that no longer renders counts all its texts as printed,** so an error there loses none.
- **White space in a term or a form matches any white space,** a line break included, and the wording
  stored is on one line, because a glossary entry has none.
- **The glossary is compared as loosely as the answer:** ignoring letter case, and the simple plural
  when the source is English. The entry that left a term out is named.
- **A malformed item of an answer costs itself.** Only an answer that is not JSON with a list of terms
  fails as `INVALID`. A term the answer lists twice is one term, with the forms of both.
- **A pending check ends as `STALLED` when no provider is configured any more.** It is not kept for one
  configured later, because the administrator confirmed the provider the page named.
- **The warning about texts sent on the second test alone** is logged when a check is asked for, not each
  time the page is opened.
- **The link fills in a fixed translation only.** To keep a term as written instead, a person types it in
  the glossary's other form, as before.
- **The filled-in form says so,** and asks for a look at the capital letters: a form is stored as the
  first cited text writes it, which can be the start of a sentence, and the glossary is exact.
- **A form is not offered when both languages are the same one,** such as `en` and `en-GB`. The glossary
  refuses such a pair.
- **A link that finds nothing says nothing.** The page opens as it always does, whether the check, the
  position, or the offer isn't there, or the reader is a member.

## Amendment, 2027-01-02: what the first real answers showed

- Status: Accepted
- Tracked by: [#112](https://github.com/hoangluongtran0309/ReleaseFlow/issues/112)

gpt-6-luna answered the term check six times on 2027-01-02: three times for the Vietnamese notes of
dbvault's v1.4.0, and three times for those of v0.2.0. The requests were the ones the code builds. All
six answers were complete, and each request was sent once. Neither the prompt, the schema, nor anything
else that is sent changes with this amendment.

| Release | Estimated input | Real input | Output | Seconds | Terms listed |
|---|---|---|---|---|---|
| v1.4.0 | 4,254 | 4,036 | 6,807, 3,756, 4,090 | 40.4, 22.8, 26.2 | 9, 8, 9 |
| v0.2.0 | 18,372 | 16,902 | 6,629, 4,824, 4,448 | 41.7, 30.6, 26.4 | 13, 11, 11 |

Reasoning was 86 percent of the output. Of the 388 citations in the answers, the texts did not bear out
31, and ReleaseFlow dropped those.

### A check may take five minutes

The 2027-01-01 amendment left the limit to these answers. The model wrote about 160 tokens a second. At
half that speed, 60 seconds end an answer at about 4,800 tokens, so three of the six would have been lost
after they were billed.

- **A term check may take five minutes, or `RELEASEFLOW_AI_TIMEOUT` when that is longer.** At half the
  measured speed, an answer that uses all 16,000 tokens takes about 200 seconds.
- **Classification keeps `RELEASEFLOW_AI_TIMEOUT`.** There is no new setting.
- **A claim counts as stopped after twice the limit and a minute,** since a request whose temperature is
  refused is sent a second time (ADR-0039).

### The newest result stays

The answers differ, so people will ask again. The page showed only the latest check, so a list went away
while another check ran, and for good when that one failed. **The page and the API now keep a language's
newest result until a newer check succeeds.** The page shows the check under way, or the failure, above the
list. The API has both: `latest`, and `result`, the newest check that succeeded. A newer success replaces
the list even when it found nothing. The results of several checks are not joined.

### The estimate can be too high

The estimate was 5 and 9 percent above the real count. The page no longer says that the real count is
usually higher, only that it depends on the model. How the estimate is made, and the cap on it, stay.

### One check is a sample

| | v1.4.0 | v0.2.0 |
|---|---|---|
| Different terms in the three lists | 13 | 25 |
| In all three | 5 | 3 |
| In two | 3 | 4 |
| In one | 5 | 18 |

"client" was in all three lists for v1.4.0, and in only one for v0.2.0, where it reads three ways. So the
page says above its other limits that the AI doesn't find every such term and that another check can find
others, and says beside the button that a new check replaces the list. The guide gives these numbers.

### Two sentences corrected

- **The real input isn't above the estimate on every provider.** The sections above say that the estimate
  undercounts translated text, and [Corrected sizes](#corrected-sizes) that it counts less than the real
  input. For gpt-6-luna it counts more. Other models have not been measured.
- **Retention is listed in phrases, never alone.** The record expects the replay of v1.4.0 to list
  retention with its forms. All three answers list "retention policy" with both, "chính sách lưu trữ" and
  "chính sách lưu giữ", and none lists "retention" on its own. A phrase with the term and its forms is the
  finding this check is for.
