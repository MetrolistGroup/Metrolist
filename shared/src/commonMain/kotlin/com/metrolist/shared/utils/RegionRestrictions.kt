/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.utils

// Arab League member states, ISO 3166-1 alpha-2
private val arabCountries =
    setOf(
        "AE",
        "BH",
        "DJ",
        "DZ",
        "EG",
        "IQ",
        "JO",
        "KM",
        "KW",
        "LB",
        "LY",
        "MA",
        "MR",
        "OM",
        "PS",
        "QA",
        "SA",
        "SD",
        "SO",
        "SY",
        "TN",
        "YE",
    )

fun isArabRegion(vararg countryCodes: String?): Boolean = countryCodes.any { it?.uppercase() in arabCountries }
