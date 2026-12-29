package io.github.danix29.piggybank.core

import java.util.Base64

/**
 * The ML-DSA-65 public keys a release can be signed with. A list, so a key can be replaced: first publish an app that
 * carries both, then sign with the new one.
 */
val OTA_PUBLIC_KEYS: List<ByteArray> = listOf(
    Base64.getDecoder().decode(
        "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" +
        "nlo=",
    ),
)
