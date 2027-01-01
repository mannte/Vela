package app.vela.core.model

/**
 * What the user drives, as far as they said (SPEC 10.2): it decides which places to fill up or
 * charge are worth showing. A null or an empty field means "not said", and nothing is filtered on
 * it. Kept on the phone as the one line [encode] writes.
 */
data class CarProfile(
    val kind: Kind? = null,
    val fuel: Fuel? = null,
    /** The plugs the car takes. Empty: any. */
    val plugs: Set<Plug> = setOf(Plug.CCS, Plug.TYPE2),
    /** Slow chargers too. Off: [FAST_KW] and up. */
    val allChargers: Boolean = false,
    /** A plug-in hybrid that wants chargers as well. Off by default: most cannot charge fast. */
    val hybridCharges: Boolean = false,
) {
    enum class Kind { FUEL, HYBRID, ELECTRIC, NONE }

    enum class Fuel { E10, E5, DIESEL, LPG, CNG }

    enum class Plug { CCS, TYPE2, CHADEMO, TESLA }

    /** Gas stations are of use. Also for a user who never said what they drive. */
    val fillsUp: Boolean get() = kind == null || kind == Kind.FUEL || kind == Kind.HYBRID

    /** Chargers are of use. */
    val charges: Boolean get() = kind == Kind.ELECTRIC || (kind == Kind.HYBRID && hybridCharges)

    /** The fuel to look for, null for any. */
    val wantedFuel: Fuel? get() = fuel.takeIf { kind == Kind.FUEL || kind == Kind.HYBRID }

    fun encode(): String = listOf(
        kind?.name.orEmpty(), fuel?.name.orEmpty(), plugs.sorted().joinToString(",") { it.name },
        if (allChargers) "1" else "0", if (hybridCharges) "1" else "0",
    ).joinToString(";")

    companion object {
        /** The least output of a fast charger, in kW. */
        const val FAST_KW = 50.0

        /** Reads [encode]'s line. A word this version does not know counts as not said. */
        fun decode(line: String?): CarProfile {
            val f = line?.split(";")?.takeIf { it.size >= 5 } ?: return CarProfile()
            return CarProfile(
                kind = Kind.entries.firstOrNull { it.name == f[0] },
                fuel = Fuel.entries.firstOrNull { it.name == f[1] },
                plugs = f[2].split(",").mapNotNull { w -> Plug.entries.firstOrNull { it.name == w } }.toSet(),
                allChargers = f[3] == "1",
                hybridCharges = f[4] == "1",
            )
        }
    }
}
