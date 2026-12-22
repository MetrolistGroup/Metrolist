# AI translation models

People choose the models that the app recommends for lyrics translation. The list is [scripts/ai_models.json](../scripts/ai_models.json), ordered from best to worst for each provider. The first usable model is the provider's default. The first-time setup uses Kilo's first free model, which needs no account, or OpenRouter's first `:free` model for people who sign in there.

`scripts/update_ai_models.py` checks each model against the public OpenRouter, Kilo and [models.dev](https://models.dev) lists, then writes `AiCuratedModels.kt`. Do not edit that file by hand. A model is left out when any of these is true:

- The provider no longer lists it, marks it as deprecated or preview, or ends it within 31 days.
- It has no structured output, or it returns something other than text.
- It costs more than the `limits` in the JSON file, in USD per million tokens.
- It needs a protocol that the app does not implement.

The generated entry also records whether the model accepts `temperature` and the lowest reasoning effort it accepts. `LyricsTranslationClient` builds its request from these values, because some providers reject a request that contains an unsupported parameter.

## Changing the list

Translate a few songs with the model before you add it, including lyrics in Korean, Japanese or Arabic script. Some free models return the source text or English instead of the requested language. Then edit the JSON file and run:

```bash
python3 scripts/update_ai_models.py
python3 scripts/test_update_ai_models.py
```

`waive` skips the `price`, `status` or `structured_output` check for one model. It needs a `why`.

## Monthly update

[update-ai-models.yml](../.github/workflows/update-ai-models.yml) runs the script on the first day of each month and commits a changed `AiCuratedModels.kt` to main. It never adds a model. The job summary lists the models it left out and new OpenRouter models that pass every check, so that a person can test them.

The run fails without a commit when a provider has no usable model left, or OpenRouter or Kilo has no free one. Choose a replacement in the JSON file.
