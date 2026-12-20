// SPDX-License-Identifier: MIT
// Interface between our phrase aligner and one private WebAssembly instance.
// Include the pinned implementation in this translation unit to read its
// vocabulary. The engine and combined build are subject to Oído's GPLv3.
#include <stdint.h>
#include <stdlib.h>
#include "tasr_nemo.c"

enum { MAX_STEPS = 502, SYMBOLS = 1025 };
static int timesteps, length;
static uint32_t spans[MAX_STEPS][3];
static float emissions[MAX_STEPS][SYMBOLS];

#define EXPORT(label) __attribute__((export_name(label)))

EXPORT("allocate") void *reserve_buffer(size_t size) {
    if (!size || size > 14000000) return NULL;
    return aligned_alloc(16, (size + 15) & ~(size_t)15);
}

EXPORT("scores") const void *score_table(void) { return emissions; }
EXPORT("pieces") const void *token_table(void) { return spans; }
EXPORT("frames") int frame_count(void) { return timesteps; }
EXPORT("count") int token_count(void) { return length; }

EXPORT("decode")
int transcribe_phrase(const uint8_t *acoustic, int acoustic_size,
                      const uint8_t *lexicon, int lexicon_size,
                      const int16_t *pcm, int samples) {
    length = timesteps = 0;
    if (samples < 320 || samples > 320000 || !pcm || !acoustic || !lexicon)
        return 0;
    int result = 0;
    tasr_nemo_t *model = tasr_nemo_load(acoustic, acoustic_size);
    tasr_lm_t *words = tasr_lm_load(lexicon, lexicon_size);
    tasr_decoder_t *decoder = NULL;
    if (!model || model->V + 1 != SYMBOLS || !words) goto done;
    decoder = tasr_decoder_create(words, SYMBOLS, 6, 8,
                                  tasr_lm_weight(words, .3f),
                                  tasr_lm_bonus(words, .5f));
    if (!decoder) goto done;
    char scratch[4096];
    int ids[MAX_STEPS];
    if (tasr_nemo_transcribe(model, pcm, samples, decoder, scratch, sizeof scratch,
                             &emissions[0][0], MAX_STEPS, &timesteps) <= 0 ||
        timesteps <= 0 || timesteps > MAX_STEPS) goto done;
    int n = tasr_decoder_best(decoder, ids, MAX_STEPS);
    if (n < 1 || n > timesteps) goto done;
    for (int i = 0; i < n; ++i) {
        int id = ids[i];
        if (id < 0 || id >= model->V) goto done;
        // Strings live inside the caller's original immutable model buffer.
        spans[i][0] = (uint32_t)id;
        spans[i][1] = (uintptr_t)model->tok[id];
        spans[i][2] = model->tok_len[id];
    }
    length = n;
    result = 1;
done:
    if (decoder) tasr_decoder_free(decoder);
    if (words) tasr_lm_free(words);
    if (model) tasr_nemo_free(model);
    return result;
}
