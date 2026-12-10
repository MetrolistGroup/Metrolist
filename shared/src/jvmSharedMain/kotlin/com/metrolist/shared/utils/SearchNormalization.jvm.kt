package com.metrolist.shared.utils

import java.text.Normalizer

internal actual fun decomposeCanonical(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)

internal actual fun composeCanonical(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
