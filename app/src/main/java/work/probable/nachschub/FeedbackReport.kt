package work.probable.nachschub

/**
 * feedback.json (docs/feedback-json.md), read without
 * Android types. Every key is optional: a missing or wrongly typed value gives an empty list, null or 0, so
 * schema 1 files (no colour groups, no vote fields, no `schema` key) parse too.
 */
data class FeedbackReport(
    val schema: Int,
    val generated: String,
    val basis: Basis,
    val label: String,
    val minN: Int,
    val groups: Map<String, List<GroupRow>>,
    val tooFew: Map<String, List<SmallRow>>,
    val top: List<ItemRow>,
    val bottom: List<ItemRow>,
    val comments: List<CommentRow>,
    val more: List<String>,
    val less: List<String>,
    val liked: List<String>,
    val votes: Votes,
) {
    data class Basis(
        val dateFrom: String, val dateTo: String, val days: Int, val sessions: Int, val impressions: Int,
        val firstViews: Int, val labelled: Int, val likes: Int, val downvotes: Int, val comments: Int,
        val caveat: String?,
    )

    data class GroupRow(
        val value: String, val n: Int, val medianDwellS: Double?, val meanResidual: Double?, val se: Double?,
        val comments: Int, val votedN: Int, val up: Int, val down: Int, val quizHalf: Int,
    )

    data class SmallRow(val value: String, val n: Int)
    data class ItemRow(val id: String, val template: String, val caption: String, val residual: Double?, val dwellS: Double?)
    data class CommentRow(val time: String, val item: String, val caption: String, val text: String)
    data class Downvoted(val id: String, val caption: String, val format: String, val template: String)

    /** One feature group in the AUC comparison; [auc] is null when the group had no data. */
    data class Compare(
        val name: String, val auc: Double?, val lo: Double?, val hi: Double?, val loAdj: Double?,
        val coverage: Double, val columns: Int, val behindBest: Double?, val behindLo: Double?,
    )

    data class Neighbour(val downItems: Int, val meanCosDown: Double?, val meanCosRandom: Double?, val p: Double?)
    data class RateRow(val value: String, val n: Int, val down: Int, val up: Int, val quiz: Int, val rate: Double?)

    data class Votes(
        val state: String, val votingSessions: Int, val items: Int, val down: Int, val up: Int, val legacyUp: Int,
        val quizHalf: Int, val legacyUpAll: Int, val minDown: Int, val downvoted: List<Downvoted>,
        val baseRate: Double?, val best: String?, val compare: List<Compare>,
        val neighbourVis: Neighbour?, val neighbourCap: Neighbour?,
        val rates: Map<String, List<RateRow>>, val colourRates: List<RateRow>, val conclusions: List<String>,
    ) {
        val full get() = state == "analysis"
    }

    companion object {
        /** Dimensions in the order the pages show them. */
        val TOPIC_DIMS = listOf("purpose", "topic", "blog")
        val PRODUCTION_DIMS = listOf("source", "format", "media", "sound")
        val COLOUR_DIMS = listOf("brightness", "colourfulness", "hue")

        /** The report, or null when [text] is not a JSON object. */
        fun parse(text: String): FeedbackReport? {
            val root = MiniJson.parseOrNull(text.trimStart('﻿')) as? Map<*, *> ?: return null
            val b = root.obj("basis")
            val v = root.obj("votes")
            val obs = root.obj("observations")
            fun groupMap(key: String) = root.obj(key).entries.associate { (k, rows) -> k.toString() to rows.list().mapNotNull { r -> r.asObj()?.group() } }
            val tooFew = root.obj("too_few").entries.associate { (k, rows) ->
                k.toString() to rows.list().mapNotNull { r -> r.asObj()?.let { SmallRow(it.str("value"), it.int("n")) } }
            }
            return FeedbackReport(
                schema = root.int("schema", 1),
                generated = root.str("generated"),
                basis = Basis(b.str("date_from"), b.str("date_to"), b.int("days"), b.int("sessions"), b.int("impressions"),
                    b.int("first_views"), b.int("labelled"), b.int("likes"), b.int("downvotes"), b.int("comments"),
                    (b["caveat"] as? String)?.takeIf { it.isNotBlank() }),
                label = root.str("label"),
                minN = root.int("min_n", 8),
                groups = groupMap("groups"),
                tooFew = tooFew,
                top = root["top"].list().mapNotNull { it.asObj()?.item() },
                bottom = root["bottom"].list().mapNotNull { it.asObj()?.item() },
                comments = root["comments"].list().mapNotNull { it.asObj()?.let { c ->
                    CommentRow(c.str("time"), c.str("item"), c.str("caption"), c.str("text")) } },
                more = obs["more"].strings(), less = obs["less"].strings(), liked = obs["liked"].strings(),
                votes = votes(v),
            )
        }

        private fun votes(v: Map<*, *>): Votes {
            val compare = v.obj("compare")
            val order = listOf("topic", "production", "colour", "embedding") + compare.keys.map { it.toString() }
            val rows = order.distinct().mapNotNull { name ->
                val c = compare[name].asObj() ?: return@mapNotNull null
                Compare(name, c.dbl("auc"), c.dbl("lo"), c.dbl("hi"), c.dbl("lo_adj"), c.dbl("coverage") ?: 0.0,
                    c.int("columns"), c.dbl("behind_best"), c.dbl("behind_lo"))
            }
            val nb = v.obj("neighbours")
            fun neighbour(k: String) = nb[k].asObj()?.let { Neighbour(it.int("down_items"), it.dbl("mean_cos_down"), it.dbl("mean_cos_random"), it.dbl("p")) }
            fun rate(r: Any?) = r.asObj()?.let { RateRow(it.str("value"), it.int("n"), it.int("down"), it.int("up"), it.int("quiz"), it.dbl("rate")) }
            return Votes(
                state = v.str("state", "too_few"), votingSessions = v.int("voting_sessions"), items = v.int("items"),
                down = v.int("down"), up = v.int("up"), legacyUp = v.int("legacy_up"), quizHalf = v.int("quiz_half"),
                legacyUpAll = v.int("legacy_up_all"), minDown = v.int("min_down", 10),
                downvoted = v["downvoted"].list().mapNotNull { it.asObj()?.let { d ->
                    Downvoted(d.str("id"), d.str("caption"), d.str("format"), d.str("template")) } },
                baseRate = v.dbl("base_rate"), best = (v["best"] as? String)?.takeIf { it.isNotEmpty() },
                compare = rows, neighbourVis = neighbour("vis"), neighbourCap = neighbour("cap"),
                rates = v.obj("rates").entries.associate { (k, l) -> k.toString() to l.list().mapNotNull(::rate) },
                colourRates = v["colour_rates"].list().mapNotNull(::rate),
                conclusions = v["conclusions"].strings(),
            )
        }

        private fun Map<*, *>.group() = GroupRow(str("value"), int("n"), dbl("median_dwell_s"), dbl("mean_residual"), dbl("se"),
            int("comments"), int("voted_n"), int("up"), int("down"), int("quiz_half"))

        private fun Map<*, *>.item() = ItemRow(str("id"), str("template"), str("caption"), dbl("residual"), dbl("dwell_s"))

        private fun Any?.asObj(): Map<*, *>? = this as? Map<*, *>
        private fun Any?.list(): List<Any?> = (this as? List<*>) ?: emptyList()
        private fun Any?.strings(): List<String> = list().filterIsInstance<String>()
        private fun Map<*, *>.obj(k: String): Map<*, *> = (this[k] as? Map<*, *>) ?: emptyMap<Any?, Any?>()
        private fun Map<*, *>.str(k: String, d: String = ""): String = (this[k] as? String) ?: d
        private fun Map<*, *>.dbl(k: String): Double? = (this[k] as? Double)?.takeIf { it.isFinite() }
        private fun Map<*, *>.int(k: String, d: Int = 0): Int = (this[k] as? Double)?.takeIf { it.isFinite() }?.toInt() ?: d
    }
}

/** exp(mean residual): the factor on the usual view time. 0 residual = x1.00. */
fun dwellFactor(residual: Double): Double = Math.exp(residual)

/** "x1.35" for a mean residual. */
fun dwellFactorText(residual: Double): String = "x" + "%.2f".format(java.util.Locale.ROOT, dwellFactor(residual))
