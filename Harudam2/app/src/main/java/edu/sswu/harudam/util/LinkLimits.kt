package edu.sswu.harudam.util

/** Original shared links are stored separately from expanded provider redirect URLs. */
object LinkLimits {
    const val MAX_SOURCE_URL_LENGTH = 8_192
    const val MAX_REDIRECT_URL_LENGTH = 32_768
    const val MAX_SHARED_TEXT_LENGTH = 65_536
}
