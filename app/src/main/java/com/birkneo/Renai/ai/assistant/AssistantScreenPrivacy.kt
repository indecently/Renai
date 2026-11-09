package com.birkneo.Renai.ai.assistant

import android.text.InputType
import java.util.Locale

/** Redaction policy for text collected from another app's Android assist hierarchy. */
internal object AssistantScreenPrivacy {
    private val sensitiveInputVariations = setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        InputType.TYPE_NUMBER_VARIATION_PASSWORD
    )
    private val sensitiveAutofillHints = setOf(
        "password",
        "currentpassword",
        "newpassword",
        "ccnumber",
        "creditcardnumber",
        "ccsecuritycode",
        "ccsc",
        "cccvv",
        "creditcardsecuritycode",
        "creditcardverificationvalue"
    )

    fun isSensitiveInput(inputType: Int, autofillHints: Array<String>?): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (variation in sensitiveInputVariations) return true
        return autofillHints.orEmpty().any { hint ->
            hint.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit) in sensitiveAutofillHints
        }
    }

    /** Query strings and fragments often contain search terms, session IDs, or access tokens. */
    fun stripUrlQueryAndFragment(url: String?): String? = url
        ?.substringBefore('#')
        ?.substringBefore('?')
        ?.trim()
        ?.takeIf(String::isNotBlank)
}
