package app.vela.core.nav

/** The two lines that say where a trip ends: a name, and what its address adds to that. */
object PlaceLines {
    /**
     * What [address] says beyond [name], null when that is nothing. A destination picked by its
     * address is named after the address's start ("12 Elm St" of "12 Elm St, Davis, CA"), so the
     * line under it is the rest ("Davis, CA") and not the street again.
     */
    fun addressUnder(name: String?, address: String?): String? {
        val a = address?.trim().orEmpty()
        val n = name?.trim().orEmpty()
        if (a.isEmpty() || a.equals(n, ignoreCase = true)) return null
        if (n.isEmpty() || !a.startsWith(n, ignoreCase = true)) return a
        val rest = a.substring(n.length)
        // "12 Elm St" is no start of "12 Elm Street".
        if (rest.first().isLetterOrDigit()) return a
        return rest.trimStart(' ', ',', ';', '\n').ifEmpty { null }
    }
}
