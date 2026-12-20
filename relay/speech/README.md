# Optional English and Spanish voice notes

The watch records up to 20 seconds of mono PCM at 16 kHz. With the speech build, choosing **Send** in Watch chat or **Send to dot** in the library sends the original WAV to your private Site. The receiving dot can retrieve that recording and an automatic transcript during the short pending window. Your private Site transcribes the recording. This option uses no separate speech API or API key. It requires adequate Site storage, memory and compute limits.

## Build locally

Use Python 3.10+, Node.js 24.12+ and Git. From the release root, the following command fetches a checked [Zig 0.15.2](https://ziglang.org/download/) compiler if needed, builds the files and runs the channel and speech tests. For a local compiler set `ZIG` to its executable and omit `--get-zig`.

```sh
python3 setup.py site ../weardots-voice --speech --get-zig
```

For a build with an installed compiler and no source downloads, add `--oido-repo PATH` with a local Git checkout containing the exact pinned revision. The builder reads the Git objects at that revision. It checks every file against [SHA256SUMS](SHA256SUMS). Use a new output path for this standalone build. For deployment use the `--starter` command in the private guide. Follow the [private setup guide](../README.md) and keep the model notices with the generated assets.

This build uses [Oído by Hashing Works, S.L.L. (Lokutor)](https://github.com/lokutor-ai/oido/tree/2feb71518aaca214abd85a7cab12b50a9b1b47cf) at revision `2feb71518aaca214abd85a7cab12b50a9b1b47cf`. The upstream [license](https://github.com/lokutor-ai/oido/blob/2feb71518aaca214abd85a7cab12b50a9b1b47cf/LICENSE) and [notices](https://github.com/lokutor-ai/oido/blob/2feb71518aaca214abd85a7cab12b50a9b1b47cf/NOTICE) for that revision describe the GPLv3 engine, NVIDIA model source, authorship and training sources. Those notices identify these four particular weights under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Other revisions may have different terms.

| Pinned source under models/ | Unmodified data in your Site |
| --- | --- |
| nemo8.tnm | public/oido/en.bin |
| nemo_lm.tlm | public/oido/en-words.bin |
| oido_es.tnm | public/oido/es.bin |
| oido_es.tlm | public/oido/es-words.bin |

The generated WebAssembly module combines the engine with [adapter.c](adapter.c). The upstream source, compiled module and model data are not distributed in this repository or APK. Review upstream license and source obligations before redistributing a combined build.

## Limits

Recognition runs only when the receiving dot requests a pending note. It can mishear names or switch languages in the wrong place, especially in noise. If a transcript is unclear, check the recording or ask for clarification. The app never automatically sends a second copy. If you prefer a text-only connection, use the default build. Existing local audio remains on your watch.

En español, esta opción envía el audio original al sitio privado solo cuando pulsas **Enviar a mi dot**. La transcripción se hace en ese sitio y puede equivocarse, sobre todo con nombres o cambios de idioma. Para mantener el audio en el reloj, usa la configuración de texto.
