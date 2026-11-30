# Third-party content

The MIT License in `LICENSE` covers AD ONE's own code and content. The items below are not AD ONE's own work and keep their own terms.

| Content | Location | Terms |
|---|---|---|
| llama.cpp (on-device AI engine) | `app/src/main/cpp/llama.cpp` (git submodule) | MIT License, © the ggml authors |
| Douay-Rheims Bible (1899 American Edition), from eBible.org | `app/src/main/assets/faith/bible/drb/` | Public domain |
| Catholic Public Domain Version of the Bible, by Ronald L. Conte Jr. | `app/src/main/assets/faith/bible/cpdv/` | Public domain |
| Scripture references of the Syro-Malabar daily readings, from the Panchangam (liturgical calendar) of the Commission for Liturgy, Syro-Malabar Major Archiepiscopal Curia | Not included in this repository | The source is published with all rights reserved, so the data is kept privately and added only to the developer's own builds. Builds from this repository show the readings as not installed. |
| Apertus language models (downloaded by the app at the user's request, not stored in this repository) | Hugging Face | Apache License 2.0, Swiss AI Initiative; community GGUF conversions by their respective authors |

Libraries pulled in by Gradle (AndroidX, Kotlin, ZXing, ML Kit, PDFBox-Android and others) are distributed under their own licences, listed in `gradle/libs.versions.toml` by name and version.
