package io.github.joeyzhou.omi.memory;

import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Deterministic CPU-only 384-dim character n-gram + token hashing embedder.
 * Enables zero-API-key local Qdrant semantic/lexical retrieval for both Chinese and English text.
 */
@Component
public class LocalTextEmbedder {

    public static final int DEFAULT_DIMENSION = 384;

    public float[] embed(String text, int dimension) {
        int dim = Math.max(64, dimension);
        float[] vec = new float[dim];
        if (text == null || text.isBlank()) {
            vec[0] = 1.0f;
            return vec;
        }
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();

        // Word-level tokens capture English/alphanumeric keywords with higher weight.
        String[] words = normalized.split("[^\\p{IsAlphabetic}\\p{IsDigit}\\p{IsIdeographic}]+");
        for (String word : words) {
            if (word.length() >= 2) {
                addFeature(vec, "w:" + word, 2.0f);
            }
        }

        // Character bigrams and trigrams provide CJK segmentation-free recall and typo resilience.
        String compact = normalized.replace(" ", "");
        for (int i = 0; i < compact.length(); i++) {
            if (i + 2 <= compact.length()) {
                addFeature(vec, "b:" + compact.substring(i, i + 2), 1.0f);
            }
            if (i + 3 <= compact.length()) {
                addFeature(vec, "t:" + compact.substring(i, i + 3), 0.8f);
            }
        }

        l2Normalize(vec);
        return vec;
    }

    private void addFeature(float[] vec, String feature, float weight) {
        long h1 = fnv1a64(feature);
        int index = Math.floorMod(h1, vec.length);
        float sign = ((h1 >>> 63) == 0L) ? 1.0f : -1.0f;
        vec[index] += sign * weight;
    }

    private long fnv1a64(String input) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < input.length(); i++) {
            hash ^= input.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private void l2Normalize(float[] vec) {
        double normSq = 0.0;
        for (float v : vec) {
            normSq += (double) v * v;
        }
        if (normSq <= 1e-12) {
            vec[0] = 1.0f;
            return;
        }
        float invNorm = (float) (1.0 / Math.sqrt(normSq));
        for (int i = 0; i < vec.length; i++) {
            vec[i] *= invNorm;
        }
    }
}
