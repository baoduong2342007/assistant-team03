package vn.team03.bepnha

import java.text.Normalizer

/** A recipe that matched a search, with text [relevance] and total [score] (including personal bonus; higher is better). */
data class RecipeMatch(val recipe: Recipe, val score: Int, val relevance: Int = score) {
    val personalBonus: Int get() = score - relevance
}

/**
 * Light personal signals that nudge the order of search results. They only add a few points to recipes that
 * already matched, so they reorder close matches but never lift a weak match over one named after the query.
 */
data class SearchPersonalization(
    val favorites: Set<String> = emptySet(),
    /** How many times each recipe was cooked recently, from [PlannerEngine.cookCounts]. */
    val cookCounts: Map<String, Int> = emptyMap(),
    /** The meal being prepared now; dishes that belong to it get a small boost. */
    val meal: Meal? = null,
)

/**
 * Free-text recipe search over dish names and ingredient names.
 *
 * Words are matched whole, not as substrings, so "cá" does not match "canh" or "cải". A query word typed with
 * Vietnamese marks only matches the same marked word ("cá" is not "cà"); a word typed without marks matches any
 * marked form ("ca" finds cá and cà). If a marked query finds nothing, it is retried ignoring marks.
 * Everyday names in [synonyms] ("thịt lợn" → thịt heo) also match, scored below a direct match in the same place.
 * Matches in the dish name outrank matches in its ingredients, and results are sorted by score.
 */
class RecipeSearch(recipes: Collection<Recipe>, synonyms: Map<String, List<String>> = emptyMap()) {
    private class Word(val marked: String, val plain: String)
    private class Entry(val recipe: Recipe, val name: List<Word>, val ingredients: List<List<Word>>) {
        val allIngredientWords = ingredients.flatten()
    }
    /** One or two query words; when they name a synonym, the catalog phrases they stand for. */
    private class QueryUnit(val words: List<Word>, val targets: List<List<Word>>)
    private class Synonym(val key: List<Word>, val targets: List<List<Word>>)

    private val entries: Map<String, Entry> = recipes.associate { recipe ->
        recipe.id to Entry(recipe, tokens(recipe.name), recipe.ingredients.map { tokens(it.name) })
    }
    private val synonymList: List<Synonym> = synonyms.map { (key, targets) -> Synonym(tokens(key), targets.map(::tokens)) }
        .filter { it.key.isNotEmpty() }
    private val maxSynonymWords: Int = synonymList.maxOfOrNull { it.key.size } ?: 0

    /**
     * Ranks [candidates] for [query]. A recipe must match every query word. With [prefixLastWord], the last word
     * may also match the start of a longer word ("ca" → "canh"), scored below whole-word matches, so results keep
     * up while the user is still typing. [personal] adds a small boost for saved, often-cooked and in-season
     * dishes. A blank query returns every candidate, ordered only by [personal] (original order without it).
     */
    fun search(
        query: String,
        candidates: Collection<Recipe>,
        prefixLastWord: Boolean = true,
        personal: SearchPersonalization? = null,
    ): List<RecipeMatch> {
        val words = tokens(query)
        if (words.isEmpty()) return candidates.map { RecipeMatch(it, score = bonus(it, personal), relevance = 0) }.sortedByDescending { it.score }
        val strict = rank(words, candidates, prefixLastWord, ignoreMarks = false, personal)
        if (strict.isNotEmpty() || words.none { it.marked != it.plain }) return strict
        return rank(words, candidates, prefixLastWord, ignoreMarks = true, personal)
    }

    private fun rank(
        words: List<Word>, candidates: Collection<Recipe>, prefixLastWord: Boolean, ignoreMarks: Boolean,
        personal: SearchPersonalization?,
    ): List<RecipeMatch> {
        val units = units(words, ignoreMarks)
        return candidates.mapNotNull { recipe ->
            val entry = entries[recipe.id] ?: return@mapNotNull null
            var total = 0
            var position = 0
            units.forEach { unit ->
                val direct = unit.words.withIndex().sumOf { (offset, word) ->
                    val prefix = prefixLastWord && position + offset == words.lastIndex
                    wordScore(entry, word, prefix, ignoreMarks).takeIf { it > 0 } ?: return@sumOf MISSING
                }.coerceAtLeast(0)
                position += unit.words.size
                val score = maxOf(direct, synonymScore(entry, unit))
                if (score == 0) return@mapNotNull null
                total += score
            }
            entry.name.firstOrNull()?.let { first ->
                when (match(words.first(), first, prefixLastWord && words.size == 1, ignoreMarks)) {
                    EXACT -> total += STARTS_WITH_WORD
                    PREFIX -> total += STARTS_WITH_PREFIX
                }
            }
            if (words.size > 1 && containsPhrase(entry.name, words, ignoreMarks)) total += PHRASE_IN_NAME
            RecipeMatch(recipe, score = total + bonus(recipe, personal), relevance = total)
        }.sortedByDescending { it.score }
    }

    /** Best direct score for one query word: in the dish name, else in its ingredients. 0 when it does not match. */
    private fun wordScore(entry: Entry, word: Word, prefix: Boolean, ignoreMarks: Boolean): Int {
        val inName = entry.name.maxOfOrNull { match(word, it, prefix, ignoreMarks) } ?: NONE
        val inIngredients = entry.allIngredientWords.maxOfOrNull { match(word, it, prefix, ignoreMarks) } ?: NONE
        return maxOf(NAME_SCORE[inName], INGREDIENT_SCORE[inIngredients])
    }

    /** Catalog phrases are canonical names, so they are compared without marks. */
    private fun synonymScore(entry: Entry, unit: QueryUnit): Int = when {
        unit.targets.any { containsPhrase(entry.name, it, ignoreMarks = true) } -> SYNONYM_IN_NAME
        unit.targets.any { target -> entry.ingredients.any { containsPhrase(it, target, ignoreMarks = true) } } -> SYNONYM_IN_INGREDIENT
        else -> 0
    }

    /** Groups query words into synonym phrases, longest first and without overlap; other words stand alone. */
    private fun units(words: List<Word>, ignoreMarks: Boolean): List<QueryUnit> {
        val result = mutableListOf<QueryUnit>()
        var index = 0
        while (index < words.size) {
            val found = (minOf(maxSynonymWords, words.size - index) downTo 1).firstNotNullOfOrNull { size ->
                val window = words.subList(index, index + size)
                val targets = synonymList.filter { synonym ->
                    synonym.key.size == size && window.indices.all { match(window[it], synonym.key[it], false, ignoreMarks) == EXACT }
                }.flatMap { it.targets }
                if (targets.isEmpty()) null else QueryUnit(window, targets)
            }
            val unit = found ?: QueryUnit(listOf(words[index]), emptyList())
            result += unit
            index += unit.words.size
        }
        return result
    }

    private fun bonus(recipe: Recipe, personal: SearchPersonalization?): Int {
        if (personal == null) return 0
        var points = 0
        if (recipe.id in personal.favorites) points += FAVORITE_BONUS
        val cooked = personal.cookCounts[recipe.id] ?: 0
        points += when {
            cooked >= OFTEN_COOKED -> COOKED_OFTEN_BONUS
            cooked > 0 -> COOKED_BONUS
            else -> 0
        }
        personal.meal?.let { meal ->
            val fits = if (meal.tray) recipe.kind in RecipeKind.trayKinds else recipe.kind == RecipeKind.BREAKFAST
            if (fits) points += MEAL_BONUS
        }
        return points.coerceAtMost(MAX_PERSONAL_BONUS)
    }

    private fun match(query: Word, word: Word, prefix: Boolean, ignoreMarks: Boolean): Int {
        val (q, w) = if (ignoreMarks || query.marked == query.plain) query.plain to word.plain else query.marked to word.marked
        return when {
            w == q -> EXACT
            prefix && w.startsWith(q) -> PREFIX
            else -> NONE
        }
    }

    private fun containsPhrase(text: List<Word>, phrase: List<Word>, ignoreMarks: Boolean): Boolean =
        phrase.isNotEmpty() && (0..text.size - phrase.size).any { start ->
            phrase.indices.all { match(phrase[it], text[start + it], false, ignoreMarks) == EXACT }
        }

    companion object {
        private const val NONE = 0
        private const val PREFIX = 1
        private const val EXACT = 2
        /** Score of a query word by match kind (NONE, PREFIX, EXACT) in the dish name and in its ingredients. */
        private val NAME_SCORE = intArrayOf(0, 4, 10)
        private val INGREDIENT_SCORE = intArrayOf(0, 2, 5)
        /** A synonym scores below a direct match in the same place. */
        private const val SYNONYM_IN_NAME = 5
        private const val SYNONYM_IN_INGREDIENT = 2
        private const val STARTS_WITH_WORD = 3
        private const val STARTS_WITH_PREFIX = 1
        private const val PHRASE_IN_NAME = 4
        /** Makes a direct match of a multi-word synonym fail as a whole when one of its words is missing. */
        private const val MISSING = -1_000

        private const val FAVORITE_BONUS = 2
        private const val COOKED_BONUS = 1
        private const val COOKED_OFTEN_BONUS = 2
        private const val OFTEN_COOKED = 3
        private const val MEAL_BONUS = 1
        /** Below the gap between an ingredient match (5) and a name match (10), so relevance always comes first. */
        private const val MAX_PERSONAL_BONUS = 4

        private val separators = "[^\\p{L}\\p{N}]+".toRegex()

        /** Lowercase words with Vietnamese marks kept (NFC) and with them removed. */
        private fun tokens(text: String): List<Word> =
            Normalizer.normalize(text.lowercase(PlannerEngine.locale), Normalizer.Form.NFC)
                .split(separators).filter(String::isNotEmpty)
                .map { Word(it, PlannerEngine.words(it)) }
                .filter { it.plain.isNotEmpty() }
    }
}
