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
does now. All three were captured on 2027-01-02, with the prompt as revised after the round of
gpt-6-luna (ADR-0037, amended 2027-01-02). A deliberate change to the request, such as a new instruction, captures them again.
