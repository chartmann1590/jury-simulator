package com.charles.jurysim.util

import kotlin.random.Random

/**
 * Case-variety machinery.
 *
 * Why this exists: the case generator used to let the language model pick
 * the charge itself from the allowlist. With an identical prompt every
 * time, the model returned its modal completion on every run — the same
 * fraud case, same defendant name, same fact pattern (6/6 observed
 * generations were "The People vs. Marcus Thorne, Fraud"). Now the app
 * picks the charge and scenario seeds itself and hands them to the model
 * as fixed facts it must build around.
 */
object CaseFactory {

    /**
     * Shuffle-bag over the charge allowlist: every charge is drawn once
     * before any repeats, and the same charge never comes up twice in a
     * row across a reshuffle.
     */
    class ChargeDeck(
        private val charges: List<String>,
        private val random: Random = Random.Default
    ) {
        private var remaining: MutableList<String> = mutableListOf()
        private var lastDrawn: String? = null

        fun next(): String {
            if (remaining.isEmpty()) {
                remaining = charges.shuffled(random).toMutableList()
                if (charges.size > 1 && remaining.first() == lastDrawn) {
                    val last = remaining.lastIndex
                    val tmp = remaining[0]
                    remaining[0] = remaining[last]
                    remaining[last] = tmp
                }
            }
            val drawn = remaining.removeAt(0)
            lastDrawn = drawn
            return drawn
        }
    }

    val SETTINGS: List<String> = listOf(
        "Chicago, Illinois",
        "Austin, Texas",
        "Denver, Colorado",
        "Portland, Oregon",
        "Atlanta, Georgia",
        "Phoenix, Arizona",
        "Columbus, Ohio",
        "Nashville, Tennessee",
        "Salt Lake City, Utah",
        "Raleigh, North Carolina",
        "Milwaukee, Wisconsin",
        "Boise, Idaho",
        "Richmond, Virginia",
        "Des Moines, Iowa"
    )

    val DEFENDANT_CONTEXTS: List<String> = listOf(
        "a small-business owner",
        "a rideshare driver",
        "a warehouse supervisor",
        "a college student",
        "a retired electrician",
        "a restaurant manager",
        "a delivery driver",
        "a bookkeeper",
        "a construction worker",
        "a staff nurse",
        "a used-car salesman",
        "a landlord",
        "a high-school teacher",
        "a freelance graphic designer"
    )

    fun randomSetting(random: Random = Random.Default): String = SETTINGS.random(random)

    fun randomDefendantContext(random: Random = Random.Default): String =
        DEFENDANT_CONTEXTS.random(random)

    /** Distinctive keywords that identify a charge inside generated text. */
    fun chargeKeywords(charge: String): List<String> = when {
        charge.startsWith("DUI") -> listOf("DUI", "driving under the influence", "drunk driving")
        charge == "drug possession" -> listOf("drug possession", "possession of a controlled substance", "drug")
        else -> listOf(charge)
    }

    /** True if [chargesText] (the model's CHARGES line) names [charge]. */
    fun matchesCharge(chargesText: String, charge: String): Boolean =
        chargeKeywords(charge).any { chargesText.contains(it, ignoreCase = true) }
}
