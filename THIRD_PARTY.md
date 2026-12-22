# Third-party notices

- The watch and Mac bridge incorporate work from Dot on Wrist by niwachipi and samyeei. Keep the [MIT copyright and permission notice](licenses/Dot-on-Wrist-MIT.txt) with redistributions.
- Some controls use adapted [Google Material Icons](https://github.com/google/material-design-icons) under [Apache 2.0](licenses/Material-Icons-LICENSE.txt).
- The optional Mac installer downloads the dependencies listed in [requirements.txt](mac/requirements.txt) and, for calls only, [calls.txt](mac/calls.txt). BlackHole and SwitchAudioSource are installed separately. The watch installer offers [Android Platform-Tools](https://developer.android.com/tools/releases/platform-tools) under Google's own terms. This kit includes none of those binaries.
- The [Gradle wrapper](https://gradle.org/release-checksums/) is from Gradle 9.3.1 and includes its original license. See [Apache 2.0](licenses/Gradle-Apache-2.0.txt) and the [Gradle notice](licenses/Gradle-NOTICE.txt). The wrapper configuration pins the distribution checksum.
- The browser demo bundles unmodified Latin variable fonts from Fontsource. [Bricolage Grotesque 5.3.2](https://www.npmjs.com/package/@fontsource-variable/bricolage-grotesque/v/5.3.2) and [DM Sans 5.3.1](https://www.npmjs.com/package/@fontsource-variable/dm-sans/v/5.3.1) each include their SIL Open Font License and copyright notices in [docs/fonts](docs/fonts).
- The optional private speech build downloads a pinned version of Oído separately. See [the speech guide](relay/speech/README.md) for upstream attribution, license references and model names.
- Android, Wear OS, ChatGPT, Dots and product names identify their respective platforms. WearDots is an independent community project. No connected accounts or personal relay deployments are included.

## Portraits

The included looks are Lime, Pearl, Tide, Bloom, Ember, Nova and Pip. The optional Dots picker references six public images from [Dots in ChatGPT](https://chatgpt.com/dots/) and [Introducing Dots](https://openai.com/index/introducing-dots/). Their source URLs and expected SHA-256 values are in [docs/dots.js](docs/dots.js). The hosted preview displays these images from OpenAI’s image host when you select Dots or open a Dots preview link. The installer retrieves them for the watch you select.

The repository, APKs and ZIP contain no OpenAI portrait files. The project’s MIT license covers none of the third-party portraits, marks, user photographs or pet sheets. Their respective rights holders retain their rights. Import only content you have permission to use. Public availability does not grant permission to redistribute a collection or imply endorsement.

For the layout of local Codex pets see the [Codex pet contract](https://github.com/openai/skills/blob/main/skills/.curated/hatch-pet/references/codex-pet-contract.md).
