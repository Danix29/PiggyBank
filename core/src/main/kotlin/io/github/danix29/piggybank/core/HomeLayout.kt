package io.github.danix29.piggybank.core

/** The blocks of the home screen the user can hide or reorder. The header and the cards that ask for something stay where they are. */
enum class HomeBlock(val key: String, val label: String) {
    REVIEWS("reviews", "Por revisar"),
    UPCOMING("upcoming", "Próximos pagos"),
    INVEST("invest", "Patrimonio e inversiones"),
    BREAKDOWN("breakdown", "Dónde va el dinero"),
    BALANCES("balances", "Saldos"),
}

data class HomeLayout(val order: List<HomeBlock>, val hidden: Set<HomeBlock>) {
    val visible: List<HomeBlock> get() = order.filter { it !in hidden }

    fun toggle(block: HomeBlock) = copy(hidden = if (block in hidden) hidden - block else hidden + block)

    /** One place up (-1) or down (+1); at the ends nothing happens. */
    fun move(block: HomeBlock, step: Int): HomeLayout {
        val from = order.indexOf(block)
        val to = (from + step).coerceIn(order.indices)
        if (from < 0 || from == to) return this
        return copy(order = order.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun orderSetting() = order.joinToString(",") { it.key }
    fun hiddenSetting() = hidden.joinToString(",") { it.key }

    companion object {
        /** Whatever is unknown or repeated in the saved text is dropped, and the blocks it forgot come at the end. */
        fun of(order: String?, hidden: String?): HomeLayout {
            val byKey = HomeBlock.entries.associateBy { it.key }
            val known = order.orEmpty().split(',').mapNotNull { byKey[it.trim()] }.distinct()
            return HomeLayout(known + HomeBlock.entries.filter { it !in known }, hidden.orEmpty().split(',').mapNotNull { byKey[it.trim()] }.toSet())
        }
    }
}

/** Every word of the search has to appear in one of the [texts], without caring about accents or case. */
fun matchesSearch(query: String, vararg texts: String): Boolean {
    val words = query.folded().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return true
    val haystack = texts.joinToString(" ") { it.folded() }
    return words.all { it in haystack }
}
