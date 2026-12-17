package com.wisdomose.journalbuddy.ui.review

import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import java.math.BigDecimal

/** The six text fields of a review, in the order the screen shows them. */
enum class ReviewText { Bias, News, Limits, WentWell, WentWrong, DoDifferently }

/** The three 1–5 scores. */
enum class ReviewScore { Sleep, Focus, Patience }

/**
 * A day's review as the screen edits it (PLAN.md §6 `daily_reviews`): blank text is no text, a score
 * is 1–5 or none. PUT /reviews/{date} writes the whole of it, so [toPut] sends every field.
 */
data class ReviewForm(
    val text: Map<ReviewText, String> = emptyMap(),
    val scores: Map<ReviewScore, Int> = emptyMap(),
    val reviewedAt: String? = null,
) {
    fun text(field: ReviewText): String = text[field].orEmpty()
    fun score(field: ReviewScore): Int? = scores[field]

    fun withText(field: ReviewText, value: String) = copy(text = text + (field to value))

    /** Tapping the score already set clears it. */
    fun withScore(field: ReviewScore, value: Int): ReviewForm {
        require(value in 1..5)
        return copy(scores = if (scores[field] == value) scores - field else scores + (field to value))
    }

    val isEmpty: Boolean get() = text.values.all { it.isBlank() } && scores.isEmpty() && reviewedAt == null

    fun toPut(clientUpdatedAt: String): PutDailyReviewDto {
        fun t(f: ReviewText) = text(f).takeIf { it.isNotBlank() }
        fun n(f: ReviewScore) = score(f)?.toLong()
        return PutDailyReviewDto(
            clientUpdatedAt = clientUpdatedAt,
            planBias = t(ReviewText.Bias), planNews = t(ReviewText.News), planLimits = t(ReviewText.Limits),
            wentWell = t(ReviewText.WentWell), wentWrong = t(ReviewText.WentWrong), doDifferently = t(ReviewText.DoDifferently),
            sleep = n(ReviewScore.Sleep), focus = n(ReviewScore.Focus), patience = n(ReviewScore.Patience),
            reviewedAt = reviewedAt,
        )
    }

    /** Same content as [other], ignoring blank-versus-missing text. */
    fun sameAs(other: ReviewForm): Boolean =
        ReviewText.entries.all { text(it).trim() == other.text(it).trim() } && scores == other.scores && reviewedAt == other.reviewedAt

    companion object {
        fun of(dto: DailyReviewDto?): ReviewForm = if (dto == null) ReviewForm() else of(
            dto.planBias, dto.planNews, dto.planLimits, dto.wentWell, dto.wentWrong, dto.doDifferently,
            dto.sleep, dto.focus, dto.patience, dto.reviewedAt,
        )

        fun of(put: PutDailyReviewDto): ReviewForm = of(
            put.planBias, put.planNews, put.planLimits, put.wentWell, put.wentWrong, put.doDifferently,
            put.sleep, put.focus, put.patience, put.reviewedAt,
        )

        private fun of(
            bias: String?, news: String?, limits: String?, well: String?, wrong: String?, differently: String?,
            sleep: Long?, focus: Long?, patience: Long?, reviewedAt: String?,
        ): ReviewForm {
            val text = listOf(
                ReviewText.Bias to bias, ReviewText.News to news, ReviewText.Limits to limits,
                ReviewText.WentWell to well, ReviewText.WentWrong to wrong, ReviewText.DoDifferently to differently,
            ).mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
            val scores = listOf(ReviewScore.Sleep to sleep, ReviewScore.Focus to focus, ReviewScore.Patience to patience)
                .mapNotNull { (k, v) -> v?.toInt()?.takeIf { it in 1..5 }?.let { k to it } }.toMap()
            return ReviewForm(text, scores, reviewedAt)
        }

        /**
         * What the phone's version kept after a 409 had that the server's doesn't: each text field that
         * differs (with the phone's text, empty when the phone had none) and each score that differs.
         */
        fun differences(mine: ReviewForm, server: ReviewForm): Differences = Differences(
            text = ReviewText.entries.filter { mine.text(it).trim() != server.text(it).trim() }.map { it to mine.text(it) },
            scores = ReviewScore.entries.filter { mine.score(it) != server.score(it) }.map { it to mine.score(it) },
        )
    }

    data class Differences(val text: List<Pair<ReviewText, String>>, val scores: List<Pair<ReviewScore, Int?>>)
}

/**
 * A day's totals from the trades on this phone (PLAN.md §9: the app works day totals out from its trades):
 * how many were opened that day, and the net R of the closed ones that have R.
 */
data class DayTotals(val trades: Int, val closed: Int, val netR: BigDecimal) {
    companion object {
        fun of(trades: List<TradeDto>): DayTotals {
            val closed = trades.filter { it.status == TradeDto.Status.closed }
            val net = closed.mapNotNull { it.realizedR?.toBigDecimalOrNull() }.fold(BigDecimal.ZERO, BigDecimal::add)
            return DayTotals(trades.size, closed.size, net)
        }
    }
}
