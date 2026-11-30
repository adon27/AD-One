# Licences and third-party content

AD ONE has two licences for its own work:

- **Code**: the MIT License in [`LICENSE`](LICENSE).
- **Reading Corner idea cards** (`app/src/main/assets/reading/`): [Creative Commons Attribution 4.0 International (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/), the same licence as the [AD ONE Library](https://github.com/adon27/AD-One-Library). Credit "AD ONE Library by Adon Dominic" when you share or adapt them. The cards are original summaries; the books they describe belong to their authors and publishers.

The items below are not AD ONE's own work and keep their own terms.

| Content | Location | Source and terms |
|---|---|---|
| llama.cpp (on-device AI engine) | `app/src/main/cpp/llama.cpp` (git submodule) | MIT License, © the ggml authors |
| Douay-Rheims Bible (1899 American Edition) | `app/src/main/assets/faith/bible/drb/` | Public domain; text from eBible.org |
| Catholic Public Domain Version of the Bible, by Ronald L. Conte Jr. | `app/src/main/assets/faith/bible/cpdv/` | Public domain; text from sacredbible.org |
| Traditional Catholic prayers in English and Malayalam | `app/src/main/assets/faith/prayers.json` | Traditional common prayers in the wording generally used by Catholics in Kerala, written down for this app; not taken from a particular printed edition. Liturgical texts (the Holy Qurbana, the Liturgy of the Hours) are not included. Prayers marked "composed for this app" are AD ONE's own. |
| Chaplet of Divine Mercy | `app/src/main/assets/faith/prayers.json` | The prayers come from the *Diary of Saint Maria Faustina Kowalska*; the English translation of the Diary is © Marians of the Immaculate Conception, Stockbridge, Massachusetts. |
| Syro-Malabar daily readings (Scripture references from the Commission for Liturgy's Panchangam) | Not included in this repository | The source is published with all rights reserved, so the data is kept privately and added only to the developer's own builds. Builds from this repository show the readings as not installed. |
| List of browsers trusted to make passkey requests | `app/src/main/assets/passkey/privileged_browsers.json` | Google's published Credential Manager list of privileged browsers (https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json), bundled as published so the app can check which browser is asking. The source states no licence. |
| Apertus language models (optional) | Not stored in this repository | Downloaded by the app, only when the user asks, from third-party Hugging Face repositories (community GGUF conversions of the Swiss AI Initiative's Apertus models). Use of the models is subject to the Apertus licence (Apache License 2.0) and the Apertus Acceptable Use Policy published with the models. |

Libraries pulled in by Gradle (AndroidX, Kotlin, ZXing, ML Kit, PDFBox-Android and others) are distributed under their own licences, listed in `gradle/libs.versions.toml` by name and version.
