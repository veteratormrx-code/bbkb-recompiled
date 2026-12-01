/* Recall Russian words independently of the selection list produced by tap matching. */
#include "et9kdb.h"
#include "kdb_internal.h"
#include <string.h>

#define LETTERS XT9_RANK_RU_LETTERS
#define HEADER_SIZE (4 + 4 * (LETTERS * LETTERS + 1))
#define MAX_WORD 32

static ET9U32 offset_at(const unsigned char* data, int index) {
    const unsigned char* p = data + 4 + 4 * index;
    return (ET9U32)p[0] | ((ET9U32)p[1] << 8) | ((ET9U32)p[2] << 16) | ((ET9U32)p[3] << 24);
}

static const unsigned char* find_bucket(const unsigned char* data, size_t size, int first, int last,
                                        const unsigned char** end) {
    int bucket = first * LETTERS + last;
    ET9U32 start_offset = offset_at(data, bucket);
    ET9U32 end_offset = offset_at(data, bucket + 1);
    if (start_offset > end_offset || end_offset > size - HEADER_SIZE) return NULL;
    *end = data + HEADER_SIZE + end_offset;
    return data + HEADER_SIZE + start_offset;
}

float xt9kdb_ru_frequency(const unsigned char* data, size_t size, const ET9SYMB* word, int len) {
    if (!data || size < HEADER_SIZE || memcmp(data, "RUS1", 4) || len < 2 || len > MAX_WORD) return -1;
    unsigned char encoded[MAX_WORD];
    for (int i = 0; i < len; i++) {
        int letter = xt9kdb_rank_ru_letter(word[i]);
        if (letter < 0) return -1;
        encoded[i] = (unsigned char)letter;
    }
    const unsigned char* end = NULL;
    const unsigned char* p = find_bucket(data, size, encoded[0], encoded[len - 1], &end);
    for (; p && end - p >= 2;) {
        int letters = *p++;
        float frequency = *p++ / 10.0f;
        if (letters < 2 || letters > MAX_WORD || end - p < letters) break;
        if (letters == len && !memcmp(p, encoded, len)) return frequency;
        p += letters;
    }
    return -1;
}

int xt9kdb_recall_ru(const Xt9RankPath* rp, const unsigned char* data, size_t size,
                     float freq_weight, ET9SYMB* winner, float* geo, float* score) {
    if (!rp || !rp->ok || !data || size < HEADER_SIZE || memcmp(data, "RUS1", 4)) return 0;
    float start_dist[LETTERS], end_dist[LETTERS];
    for (int i = 0; i < LETTERS; i++) {
        start_dist[i] = xt9kdb_rank_key_distance(rp, rp->first, rp->russianKey[i]);
        end_dist[i] = xt9kdb_rank_key_distance(rp, rp->last, rp->russianKey[i]);
    }

    int winner_len = 0;
    for (int first = 0; first < LETTERS; first++) {
        if (start_dist[first] > 1.25f) continue;
        for (int last = 0; last < LETTERS; last++) {
            if (end_dist[last] > 1.25f) continue;
            const unsigned char* end = NULL;
            const unsigned char* p = find_bucket(data, size, first, last, &end);
            for (; p && end - p >= 2;) {
                int len = *p++;
                float frequency = *p++ / 10.0f;
                if (len < 2 || len > MAX_WORD || end - p < len) break;
                // Frequency descends within each bucket. The rest of the geometry is nonnegative.
                if (1.5f * (start_dist[first] + end_dist[last]) - freq_weight * frequency >= *score) break;
                ET9SYMB candidate[MAX_WORD];
                for (int i = 0; i < len; i++) {
                    candidate[i] = p[i] == 32 ? 0x0451 : p[i] < 32 ? 0x0430 + p[i] : 0;
                }
                p += len;
                float distance = xt9kdb_rank_score_symbols(rp, candidate, len, 0);
                float total = distance - freq_weight * frequency;
                if (total < *score) {
                    memcpy(winner, candidate, len * sizeof(*winner));
                    winner_len = len;
                    *geo = distance;
                    *score = total;
                }
            }
        }
    }
    return winner_len;
}
