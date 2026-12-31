# AI request test data

The request bodies `AiDefaultRequestBodyTest` holds each provider to, so recorded requests
still match: for OpenAI and DeepSeek, the bodies sent when `RELEASEFLOW_AI_TEMPERATURE` is unset
(ADR-0038); for Anthropic, a body that takes no temperature whatever the setting says (ADR-0045). These files are captured, never edited by hand.

| File | What it is |
| --- | --- |
| `default-request-openai.json` | The OpenAI Chat Completions body |
| `default-request-deepseek.json` | The DeepSeek Chat Completions body |
| `default-request-anthropic.json` | The Anthropic Messages body |

Source: each provider built by `AiClassifierConfiguration.create` with the API key
`test-key`, the model `<provider>-test-model`, and a stub's base URL, classifying
`OpenAiCompatibleClassifierTest.request(null, null, "en")`, as `AiDefaultRequestBodyTest`
does now. All three were captured on 2026-12-31, with the change that asks for each narrative's
passage, says what to answer without evidence, and limits OpenAI's and DeepSeek's answers (#111,
#245, #241). A deliberate change to the request, such as a new instruction, captures them again.
