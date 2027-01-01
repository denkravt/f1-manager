package com.justan.f1manager.data

data class Driver(
    val id: String,
    val name: String,
    val code: String,
    val number: Int,
    val teamId: String,
    val delta: Double, // seconds per lap vs. theoretical reference (negative = faster)
    val country: String
)

data class Team(
    val id: String,
    val name: String,
    val short: String,
    val color: Long,
    val accent: Long,
    val paceDelta: Double, // seconds per lap behind the reference car at round 1
    val powerUnit: String,
    val tier: Int, // 0 = top, 1 = midfield, 2 = back
    val driverIds: List<String>,
    val npcUpgradeCount: Int,
    val npcUpgradeGain: Double, // total seconds gained over the season
    val points2026: Int
)

data class Circuit(
    val id: String,
    val gpName: String,
    val circuitName: String,
    val city: String,
    val country: String,
    val flag: String,
    val lengthKm: Double,
    val targetPoleSec: Double,
    val flyaway: Boolean,
    val sprint: Boolean,
    val month: Int,
    val day: Int,
    val points: List<Pair<Double, Double>>,
    val downforce: Double = 0.0 // 0.00 = Monza skinny wing (low DF) .. 1.00 = Monaco barn-door wing (max DF)
) {
    val downforceLabel: String
        get() = when {
            downforce < 0.20 -> "LOW DF"
            downforce < 0.42 -> "MED-LOW DF"
            downforce < 0.60 -> "MED DF"
            downforce < 0.72 -> "MED-HIGH DF"
            downforce < 0.92 -> "HIGH DF"
            else -> "MAX DF"
        }
}

data class Round(
    val index: Int,
    val circuit: Circuit,
    val month: Int,
    val day: Int
) {
    val dateLabel: String get() = "${MONTHS[month - 1]} $day"
    val number: Int get() = index + 1
    companion object {
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}

enum class UpgradeCat(val label: String, val short: String, val icon: String) {
    POWER("Power", "Power", "⚡"),
    AERO("Aerodynamics", "Aero", "◈"),
    EFFICIENCY("Efficiency", "Efficiency", "◎")
}

data class Upgrade(
    val id: String,
    val cat: UpgradeCat,
    val name: String,
    val desc: String,
    val pts: Int,
    val costM: Double,
    val gainSec: Double
) {
    val gainLabel: String get() = String.format("+%.3fs/lap", gainSec)
}

data class FreightOption(
    val id: String, val name: String, val icon: String, val desc: String, val costM: Double
)

data class TravelOption(
    val id: String, val name: String, val icon: String, val desc: String, val costM: Double, val fatigue: Int
)

data class HotelOption(
    val id: String, val name: String, val icon: String, val desc: String, val costM: Double, val fatigue: Int
)

data class LogisticsOrder(
    val round: Int,
    val freightId: String,
    val travelId: String,
    val hotelId: String,
    val costM: Double
)

object GameData {

    const val COST_CAP_M = 215.0           // 2026 F1 operational cost cap ($215M)
    const val OPS_COST_PER_RACE_M = 7.2    // running the team for one weekend (inside cost cap)
    const val DEV_POINTS_PER_LAP = 1
    const val PRACTICE_LAPS = 3
    const val QUALI_ATTEMPTS = 3
    const val RACE_LAPS = 3
    const val TRACK_LIMIT_PENALTY_SEC = 3.0
    const val TRACK_LIMIT_OFFS = 3

    val POINTS_TABLE = intArrayOf(25, 18, 15, 12, 10, 8, 6, 4, 2, 1)

    // ---------------------------------------------------------------- teams 2026
    val teams: List<Team> = listOf(
        Team("mercedes", "Mercedes-AMG Petronas", "MER", 0xFF00D2BE, 0xFF111111, 0.00, "Mercedes", 0, listOf("antonelli", "russell"), 24, 1.10, 736),
        Team("ferrari", "Scuderia Ferrari HP", "FER", 0xFFE8002D, 0xFFFFF2B3, 0.20, "Ferrari", 0, listOf("leclerc", "hamilton"), 22, 1.00, 545),
        Team("redbull", "Oracle Red Bull Racing", "RBR", 0xFF3671C6, 0xFFE10600, 0.28, "Red Bull Ford", 0, listOf("verstappen", "hadjar"), 22, 1.00, 485),
        Team("mclaren", "McLaren Mastercard", "MCL", 0xFFFF8000, 0xFF47C7FC, 0.29, "Mercedes", 0, listOf("norris", "piastri"), 23, 1.05, 484),
        Team("racingbulls", "Visa Cash App Racing Bulls", "RB", 0xFF6692FF, 0xFFFFFFFF, 0.70, "Red Bull Ford", 1, listOf("lawson", "lindblad"), 17, 0.72, 116),
        Team("alpine", "BWT Alpine F1 Team", "ALP", 0xFF0093CC, 0xFFFF87BC, 0.78, "Mercedes", 1, listOf("gasly", "colapinto"), 16, 0.65, 89),
        Team("haas", "TGR Haas F1 Team", "HAA", 0xFFB6BABD, 0xFFE6002B, 1.08, "Ferrari", 2, listOf("ocon", "bearman"), 13, 0.50, 32),
        Team("audi", "Audi Revolut F1 Team", "AUD", 0xFF8A9099, 0xFFBB0A30, 1.12, "Audi", 2, listOf("bortoleto", "hulkenberg"), 13, 0.50, 29),
        Team("williams", "Atlassian Williams F1 Team", "WIL", 0xFF64C4FF, 0xFF041E42, 1.20, "Mercedes", 1, listOf("albon", "sainz"), 12, 0.48, 17),
        Team("aston", "Aston Martin Aramco F1 Team", "AMR", 0xFF229971, 0xFFCEDC00, 1.32, "Honda", 1, listOf("alonso", "stroll"), 12, 0.48, 7),
        Team("cadillac", "Cadillac Formula 1 Team", "CAD", 0xFFC9A227, 0xFF1C1C1C, 1.60, "Ferrari", 2, listOf("perez", "bottas"), 10, 0.60, 0)
    )
    val teamById: Map<String, Team> = teams.associateBy { it.id }

    val drivers: List<Driver> = listOf(
        Driver("antonelli", "Kimi Antonelli", "ANT", 12, "mercedes", -0.10, "Italy"),
        Driver("russell", "George Russell", "RUS", 63, "mercedes", -0.08, "Great Britain"),
        Driver("leclerc", "Charles Leclerc", "LEC", 16, "ferrari", -0.10, "Monaco"),
        Driver("hamilton", "Lewis Hamilton", "HAM", 44, "ferrari", -0.05, "Great Britain"),
        Driver("verstappen", "Max Verstappen", "VER", 3, "redbull", -0.15, "Netherlands"),
        Driver("hadjar", "Isack Hadjar", "HAD", 6, "redbull", 0.02, "France"),
        Driver("norris", "Lando Norris", "NOR", 1, "mclaren", -0.10, "Great Britain"),
        Driver("piastri", "Oscar Piastri", "PIA", 81, "mclaren", -0.09, "Australia"),
        Driver("lawson", "Liam Lawson", "LAW", 30, "racingbulls", 0.05, "New Zealand"),
        Driver("lindblad", "Arvid Lindblad", "LIN", 41, "racingbulls", 0.06, "Great Britain"),
        Driver("gasly", "Pierre Gasly", "GAS", 10, "alpine", -0.04, "France"),
        Driver("colapinto", "Franco Colapinto", "COL", 43, "alpine", 0.06, "Argentina"),
        Driver("ocon", "Esteban Ocon", "OCO", 31, "haas", 0.00, "France"),
        Driver("bearman", "Oliver Bearman", "BEA", 87, "haas", -0.02, "Great Britain"),
        Driver("bortoleto", "Gabriel Bortoleto", "BOR", 5, "audi", 0.01, "Brazil"),
        Driver("hulkenberg", "Nico Hülkenberg", "HUL", 27, "audi", 0.00, "Germany"),
        Driver("albon", "Alexander Albon", "ALB", 23, "williams", -0.03, "Thailand"),
        Driver("sainz", "Carlos Sainz", "SAI", 55, "williams", -0.06, "Spain"),
        Driver("alonso", "Fernando Alonso", "ALO", 14, "aston", -0.08, "Spain"),
        Driver("stroll", "Lance Stroll", "STR", 18, "aston", 0.05, "Canada"),
        Driver("perez", "Sergio Pérez", "PER", 11, "cadillac", -0.02, "Mexico"),
        Driver("bottas", "Valtteri Bottas", "BOT", 77, "cadillac", 0.01, "Finland")
    )
    val driverById: Map<String, Driver> = drivers.associateBy { it.id }

    const val PLAYER_ID = "PLAYER"
    const val PLAYER_NAME = "You"
    const val PLAYER_CODE = "YOU"

    // ---------------------------------------------------------------- 2026 calendar
    private fun p(vararg v: Double): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>(v.size / 2)
        var i = 0
        while (i + 1 < v.size) { out.add(v[i] to v[i + 1]); i += 2 }
        return out
    }

    val circuits: List<Circuit> = listOf(
        Circuit("australia", "Australian Grand Prix", "Albert Park Circuit", "Melbourne", "Australia", "🇦🇺", 5.278, 75.0, true, false, 3, 8,
            p(0.46,0.05, 0.62,0.10, 0.66,0.22, 0.82,0.30, 0.88,0.46, 0.78,0.58, 0.62,0.52, 0.50,0.62, 0.58,0.76, 0.46,0.90, 0.28,0.88, 0.16,0.74, 0.22,0.58, 0.14,0.42, 0.26,0.28, 0.38,0.22, 0.36,0.10), downforce = 0.46),
        Circuit("china", "Chinese Grand Prix", "Shanghai International Circuit", "Shanghai", "China", "🇨🇳", 5.451, 90.6, true, true, 3, 15,
            p(0.10,0.20, 0.42,0.22, 0.50,0.32, 0.88,0.26, 0.92,0.42, 0.72,0.48, 0.60,0.44, 0.52,0.56, 0.62,0.66, 0.80,0.62, 0.86,0.76, 0.70,0.86, 0.46,0.82, 0.34,0.70, 0.22,0.78, 0.08,0.68, 0.14,0.50, 0.06,0.36), downforce = 0.52),
        Circuit("japan", "Japanese Grand Prix", "Suzuka Circuit", "Suzuka", "Japan", "🇯🇵", 5.807, 87.0, true, false, 3, 29,
            p(0.06,0.20, 0.34,0.08, 0.52,0.16, 0.46,0.30, 0.34,0.36, 0.42,0.46, 0.60,0.42, 0.78,0.30, 0.94,0.40, 0.90,0.60, 0.74,0.72, 0.58,0.66, 0.50,0.78, 0.58,0.90, 0.40,0.92, 0.24,0.84, 0.28,0.70, 0.16,0.58, 0.08,0.40), downforce = 0.80),
        Circuit("miami", "Miami Grand Prix", "Miami International Autodrome", "Miami Gardens", "United States", "🇺🇸", 5.412, 86.2, true, true, 5, 3,
            p(0.10,0.22, 0.50,0.10, 0.90,0.20, 0.92,0.38, 0.72,0.42, 0.60,0.52, 0.78,0.60, 0.88,0.74, 0.70,0.88, 0.44,0.82, 0.50,0.68, 0.38,0.56, 0.24,0.64, 0.10,0.78, 0.04,0.50), downforce = 0.38),
        Circuit("canada", "Canadian Grand Prix", "Circuit Gilles Villeneuve", "Montreal", "Canada", "🇨🇦", 4.361, 70.7, true, true, 5, 24,
            p(0.08,0.30, 0.34,0.18, 0.58,0.20, 0.74,0.28, 0.90,0.24, 0.94,0.40, 0.80,0.50, 0.66,0.46, 0.56,0.56, 0.68,0.64, 0.84,0.62, 0.90,0.78, 0.74,0.88, 0.56,0.80, 0.44,0.72, 0.30,0.82, 0.12,0.76, 0.06,0.54), downforce = 0.28),
        Circuit("monaco", "Monaco Grand Prix", "Circuit de Monaco", "Monte Carlo", "Monaco", "🇲🇨", 3.337, 70.6, false, false, 6, 7,
            p(0.14,0.22, 0.34,0.10, 0.52,0.16, 0.62,0.28, 0.76,0.22, 0.90,0.32, 0.86,0.46, 0.70,0.48, 0.66,0.60, 0.84,0.62, 0.92,0.74, 0.80,0.86, 0.60,0.82, 0.52,0.72, 0.38,0.84, 0.20,0.88, 0.06,0.76, 0.14,0.62, 0.08,0.48, 0.18,0.38), downforce = 1.00),
        Circuit("barcelona", "Barcelona-Catalunya Grand Prix", "Circuit de Barcelona-Catalunya", "Montmeló", "Spain", "🇪🇸", 4.657, 71.5, false, false, 6, 14,
            p(0.08,0.24, 0.40,0.12, 0.72,0.16, 0.90,0.28, 0.82,0.42, 0.64,0.38, 0.54,0.48, 0.70,0.56, 0.88,0.54, 0.92,0.68, 0.72,0.78, 0.50,0.72, 0.40,0.82, 0.50,0.90, 0.30,0.92, 0.12,0.84, 0.06,0.62, 0.14,0.44), downforce = 0.82),
        Circuit("austria", "Austrian Grand Prix", "Red Bull Ring", "Spielberg", "Austria", "🇦🇹", 4.318, 64.0, false, false, 6, 28,
            p(0.10,0.24, 0.38,0.12, 0.66,0.12, 0.90,0.24, 0.86,0.40, 0.62,0.42, 0.50,0.52, 0.68,0.62, 0.88,0.60, 0.90,0.78, 0.66,0.88, 0.40,0.82, 0.28,0.72, 0.16,0.80, 0.06,0.64, 0.12,0.46), downforce = 0.36),
        Circuit("britain", "British Grand Prix", "Silverstone Circuit", "Silverstone", "Great Britain", "🇬🇧", 5.891, 84.9, false, true, 7, 5,
            p(0.10,0.30, 0.36,0.14, 0.66,0.14, 0.88,0.28, 0.82,0.44, 0.64,0.44, 0.56,0.54, 0.72,0.60, 0.90,0.56, 0.92,0.72, 0.74,0.84, 0.52,0.76, 0.40,0.84, 0.22,0.88, 0.08,0.74, 0.16,0.60, 0.06,0.48), downforce = 0.72),
        Circuit("belgium", "Belgian Grand Prix", "Circuit de Spa-Francorchamps", "Stavelot", "Belgium", "🇧🇪", 7.004, 100.5, false, false, 7, 19,
            p(0.06,0.42, 0.14,0.26, 0.30,0.22, 0.40,0.34, 0.52,0.16, 0.70,0.10, 0.86,0.18, 0.80,0.34, 0.68,0.40, 0.76,0.52, 0.90,0.58, 0.86,0.74, 0.68,0.80, 0.56,0.70, 0.44,0.80, 0.50,0.92, 0.30,0.90, 0.16,0.78, 0.22,0.62, 0.10,0.56), downforce = 0.24),
        Circuit("hungary", "Hungarian Grand Prix", "Hungaroring", "Mogyoród", "Hungary", "🇭🇺", 4.381, 75.4, false, false, 7, 26,
            p(0.12,0.22, 0.32,0.12, 0.54,0.16, 0.60,0.28, 0.48,0.36, 0.62,0.44, 0.82,0.38, 0.90,0.52, 0.76,0.62, 0.62,0.56, 0.58,0.70, 0.72,0.80, 0.62,0.90, 0.40,0.84, 0.28,0.74, 0.34,0.60, 0.18,0.54, 0.08,0.40), downforce = 0.96),
        Circuit("netherlands", "Dutch Grand Prix", "Circuit Zandvoort", "Zandvoort", "Netherlands", "🇳🇱", 4.259, 69.8, false, true, 8, 23,
            p(0.14,0.20, 0.36,0.10, 0.56,0.18, 0.50,0.32, 0.68,0.30, 0.86,0.24, 0.92,0.40, 0.80,0.52, 0.64,0.48, 0.58,0.60, 0.74,0.68, 0.86,0.82, 0.66,0.90, 0.46,0.82, 0.34,0.72, 0.20,0.82, 0.06,0.70, 0.12,0.52, 0.06,0.36), downforce = 0.90),
        Circuit("italy", "Italian Grand Prix", "Autodromo Nazionale Monza", "Monza", "Italy", "🇮🇹", 5.793, 78.8, false, false, 9, 6,
            p(0.06,0.52, 0.10,0.30, 0.40,0.24, 0.52,0.34, 0.86,0.30, 0.94,0.46, 0.90,0.62, 0.72,0.60, 0.62,0.70, 0.78,0.78, 0.70,0.90, 0.36,0.88, 0.20,0.78, 0.08,0.72), downforce = 0.00),
        Circuit("spain", "Spanish Grand Prix", "Madring", "Madrid", "Spain", "🇪🇸", 5.474, 75.0, false, false, 9, 13,
            p(0.12,0.26, 0.38,0.14, 0.62,0.18, 0.72,0.30, 0.88,0.28, 0.92,0.46, 0.76,0.54, 0.60,0.46, 0.52,0.58, 0.66,0.68, 0.84,0.68, 0.88,0.84, 0.64,0.90, 0.44,0.82, 0.30,0.88, 0.12,0.80, 0.06,0.62, 0.18,0.48), downforce = 0.64),
        Circuit("azerbaijan", "Azerbaijan Grand Prix", "Baku City Circuit", "Baku", "Azerbaijan", "🇦🇿", 6.003, 101.1, true, false, 9, 26,
            p(0.06,0.50, 0.06,0.32, 0.30,0.28, 0.46,0.22, 0.62,0.16, 0.82,0.18, 0.92,0.30, 0.84,0.40, 0.64,0.36, 0.56,0.46, 0.74,0.52, 0.90,0.56, 0.86,0.72, 0.64,0.70, 0.52,0.62, 0.42,0.72, 0.52,0.84, 0.40,0.92, 0.16,0.88, 0.08,0.72), downforce = 0.16),
        Circuit("bahrain", "Bahrain Grand Prix in Malaysia", "Sepang International Circuit", "Sepang", "Malaysia", "🇲🇾", 5.543, 92.5, true, false, 10, 4,
            p(0.06,0.36, 0.14,0.20, 0.40,0.12, 0.68,0.14, 0.90,0.26, 0.84,0.42, 0.64,0.44, 0.56,0.54, 0.74,0.60, 0.90,0.70, 0.78,0.84, 0.54,0.80, 0.42,0.72, 0.34,0.86, 0.14,0.88, 0.20,0.70, 0.06,0.58, 0.12,0.48), downforce = 0.62),
        Circuit("singapore", "Singapore Grand Prix", "Marina Bay Street Circuit", "Singapore", "Singapore", "🇸🇬", 4.940, 89.5, true, true, 10, 11,
            p(0.10,0.24, 0.42,0.10, 0.58,0.16, 0.62,0.30, 0.80,0.28, 0.90,0.40, 0.82,0.52, 0.66,0.48, 0.60,0.60, 0.76,0.66, 0.88,0.78, 0.72,0.88, 0.50,0.82, 0.42,0.72, 0.28,0.82, 0.08,0.80, 0.06,0.62, 0.18,0.52, 0.08,0.40), downforce = 0.94),
        Circuit("usa", "United States Grand Prix", "Circuit of the Americas", "Austin", "United States", "🇺🇸", 5.513, 92.5, true, false, 10, 25,
            p(0.08,0.44, 0.10,0.24, 0.36,0.14, 0.54,0.22, 0.46,0.36, 0.58,0.46, 0.86,0.36, 0.92,0.50, 0.74,0.58, 0.64,0.68, 0.82,0.78, 0.78,0.90, 0.54,0.84, 0.46,0.72, 0.36,0.86, 0.16,0.88, 0.10,0.72, 0.24,0.62, 0.06,0.58), downforce = 0.68),
        Circuit("mexico", "Mexico City Grand Prix", "Autódromo Hermanos Rodríguez", "Mexico City", "Mexico", "🇲🇽", 4.304, 75.9, true, false, 11, 1,
            p(0.08,0.34, 0.24,0.20, 0.52,0.12, 0.82,0.16, 0.92,0.30, 0.80,0.42, 0.60,0.38, 0.48,0.46, 0.62,0.52, 0.82,0.52, 0.90,0.64, 0.78,0.76, 0.72,0.88, 0.52,0.78, 0.38,0.70, 0.26,0.80, 0.10,0.86, 0.12,0.66, 0.06,0.52), downforce = 0.80),
        Circuit("brazil", "São Paulo Grand Prix", "Autódromo José Carlos Pace", "São Paulo", "Brazil", "🇧🇷", 4.309, 69.0, true, false, 11, 8,
            p(0.12,0.30, 0.34,0.12, 0.60,0.14, 0.82,0.22, 0.92,0.38, 0.80,0.48, 0.62,0.44, 0.52,0.54, 0.64,0.64, 0.82,0.62, 0.90,0.78, 0.72,0.88, 0.48,0.80, 0.36,0.72, 0.26,0.86, 0.08,0.84, 0.10,0.66, 0.20,0.52, 0.08,0.44), downforce = 0.56),
        Circuit("vegas", "Las Vegas Grand Prix", "Las Vegas Strip Circuit", "Las Vegas", "United States", "🇺🇸", 6.201, 92.3, true, false, 11, 21,
            p(0.08,0.56, 0.12,0.34, 0.34,0.26, 0.56,0.22, 0.82,0.18, 0.92,0.32, 0.82,0.44, 0.62,0.42, 0.50,0.50, 0.64,0.58, 0.84,0.56, 0.90,0.72, 0.72,0.82, 0.54,0.72, 0.40,0.64, 0.30,0.76, 0.38,0.88, 0.20,0.90, 0.08,0.78), downforce = 0.06),
        Circuit("qatar", "Qatar Grand Prix", "Lusail International Circuit", "Lusail", "Qatar", "🇶🇦", 5.419, 79.4, true, false, 11, 29,
            p(0.10,0.26, 0.36,0.12, 0.64,0.14, 0.88,0.26, 0.84,0.40, 0.64,0.40, 0.54,0.50, 0.68,0.58, 0.86,0.56, 0.90,0.72, 0.72,0.82, 0.56,0.74, 0.44,0.84, 0.56,0.92, 0.34,0.90, 0.14,0.82, 0.18,0.66, 0.06,0.56, 0.14,0.42), downforce = 0.78),
        Circuit("abudhabi", "Abu Dhabi Grand Prix", "Yas Marina Circuit", "Abu Dhabi", "United Arab Emirates", "🇦🇪", 5.281, 82.2, true, false, 12, 6,
            p(0.10,0.24, 0.36,0.10, 0.62,0.14, 0.78,0.24, 0.90,0.22, 0.94,0.38, 0.78,0.46, 0.62,0.42, 0.54,0.52, 0.68,0.60, 0.86,0.58, 0.88,0.76, 0.70,0.84, 0.54,0.74, 0.40,0.80, 0.46,0.92, 0.24,0.90, 0.10,0.76, 0.18,0.60, 0.06,0.46), downforce = 0.54)
    )
    val circuitById: Map<String, Circuit> = circuits.associateBy { it.id }
    val rounds: List<Round> = circuits.mapIndexed { i, c -> Round(i, c, c.month, c.day) }

    // ---------------------------------------------------------------- upgrades
    val upgrades: List<Upgrade> = listOf(
        Upgrade("aero1", UpgradeCat.AERO, "Front wing flap trim", "Reprofiled flaps add front-end bite in medium-speed corners.", 10, 1.4, 0.055),
        Upgrade("aero2", UpgradeCat.AERO, "Floor edge vane", "New edge vanes seal the floor and steady the rear.", 10, 1.5, 0.060),
        Upgrade("aero3", UpgradeCat.AERO, "Rear wing spoon profile", "Lower-drag spoon wing frees up top speed.", 11, 1.6, 0.060),
        Upgrade("aero4", UpgradeCat.AERO, "Sidepod inlet louvres", "Tighter inlets improve cooling efficiency and airflow.", 11, 1.6, 0.065),
        Upgrade("aero5", UpgradeCat.AERO, "Floor tunnel roof", "Raised tunnel roof lifts mid-corner downforce.", 12, 1.7, 0.065),
        Upgrade("aero6", UpgradeCat.AERO, "Diffuser ramp", "Longer ramp recovers more energy out of the rear.", 12, 1.8, 0.070),
        Upgrade("aero7", UpgradeCat.AERO, "Beam wing package", "Track-specific beam wing sharpens corner entry.", 13, 1.9, 0.075),
        Upgrade("aero8", UpgradeCat.AERO, "Major aero package", "Full bodywork revision: the biggest step of the year.", 14, 2.1, 0.080),

        Upgrade("power1", UpgradeCat.POWER, "Combustion chamber", "Revised chamber shape raises thermal efficiency.", 10, 1.5, 0.035),
        Upgrade("power2", UpgradeCat.POWER, "Turbo compressor wheel", "Lighter wheel spools faster out of slow corners.", 10, 1.5, 0.040),
        Upgrade("power3", UpgradeCat.POWER, "MGU-K deployment map", "Smarter electrical deployment across the lap.", 11, 1.6, 0.040),
        Upgrade("power4", UpgradeCat.POWER, "Fuel blend & mapping", "New blend lets the engine run leaner and harder.", 11, 1.6, 0.045),
        Upgrade("power5", UpgradeCat.POWER, "Exhaust header length", "Tuned headers improve gas flow and mid-range torque.", 12, 1.7, 0.040),
        Upgrade("power6", UpgradeCat.POWER, "Energy store cooling", "Cooler battery keeps full deployment for longer.", 12, 1.8, 0.040),
        Upgrade("power7", UpgradeCat.POWER, "Compact engine cover", "Tighter packaging reduces drag and weight.", 13, 1.9, 0.045),
        Upgrade("power8", UpgradeCat.POWER, "Full power unit upgrade", "Homologated step covering ICE, turbo and electrics.", 14, 2.1, 0.045),

        Upgrade("eff1", UpgradeCat.EFFICIENCY, "Brake duct cooling", "Better cooling keeps brake feel consistent late in a lap.", 10, 1.3, 0.035),
        Upgrade("eff2", UpgradeCat.EFFICIENCY, "Caliper piston redesign", "More progressive pedal lets drivers brake later.", 10, 1.4, 0.040),
        Upgrade("eff3", UpgradeCat.EFFICIENCY, "Lighter brake discs", "Lower unsprung mass sharpens turn-in and braking.", 11, 1.5, 0.040),
        Upgrade("eff4", UpgradeCat.EFFICIENCY, "Gearbox oil circuit", "Lower friction transmission frees a little power.", 11, 1.6, 0.040),
        Upgrade("eff5", UpgradeCat.EFFICIENCY, "Radiator core density", "Denser cores mean smaller sidepods and less drag.", 12, 1.7, 0.045),
        Upgrade("eff6", UpgradeCat.EFFICIENCY, "Fuel flow mapping", "Finer fuel-flow control saves weight over a stint.", 12, 1.7, 0.045),
        Upgrade("eff7", UpgradeCat.EFFICIENCY, "Lightweight wiring loom", "Every kilo counts: lighter loom and ancillaries.", 13, 1.8, 0.045),
        Upgrade("eff8", UpgradeCat.EFFICIENCY, "Full efficiency package", "Season-final update across braking, cooling and weight.", 14, 2.0, 0.035)
    )
    val upgradeById: Map<String, Upgrade> = upgrades.associateBy { it.id }

    val freightOptions = listOf(
        FreightOption("road", "Road trucks", "🚚", "3 trucks, 2-day drive. Standard for European rounds.", 0.18),
        FreightOption("sea", "Sea freight", "⛴", "40ft containers sail ahead. Cheapest for flyaways.", 0.38),
        FreightOption("air", "Air charter", "✈", "Chartered freighter. Fastest, most expensive.", 1.45)
    )
    val airEuroCostM = 0.95

    val travelOptions = listOf(
        TravelOption("economy", "Economy", "🎫", "Team flies scheduled. Adds staff fatigue.", 0.05, 2),
        TravelOption("premium", "Premium economy", "💺", "Standard team travel. No fatigue change.", 0.10, 0),
        TravelOption("business", "Business class", "🛋", "Rest well. Reduces staff fatigue.", 0.17, -2)
    )
    val hotelOptions = listOf(
        HotelOption("3star", "3-star hotel", "🏨", "Basic rooms. Adds staff fatigue.", 0.06, 2),
        HotelOption("4star", "4-star hotel", "🏨", "Comfortable team hotel. No fatigue change.", 0.11, 0),
        HotelOption("5star", "5-star hotel", "🏨", "Best rest before the weekend. Reduces fatigue.", 0.18, -2)
    )

    fun freightOptionsFor(roundIdx: Int): List<Pair<FreightOption, String?>> {
        // option + disabled reason (null = available)
        val round = rounds[roundIdx]
        val gap = gapDaysBefore(roundIdx)
        return freightOptions.map { f ->
            val reason: String? = when (f.id) {
                "road" -> if (round.circuit.flyaway) "Europe only" else null
                "sea" -> if (gap < 21) "Needs 21+ days (gap is $gap days)" else null
                else -> null
            }
            f to reason
        }
    }

    fun freightCostFor(roundIdx: Int, optionId: String): Double {
        if (optionId == "air") return if (rounds[roundIdx].circuit.flyaway) 1.45 else airEuroCostM
        return freightOptions.first { it.id == optionId }.costM
    }

    fun gapDaysBefore(roundIdx: Int): Int {
        if (roundIdx <= 0) return 60
        val a = dayOfYear(rounds[roundIdx - 1].month, rounds[roundIdx - 1].day)
        val b = dayOfYear(rounds[roundIdx].month, rounds[roundIdx].day)
        return (b - a).coerceAtLeast(1)
    }

    fun dayOfYear(month: Int, day: Int): Int {
        val dim = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var d = day
        for (m in 0 until month - 1) d += dim[m]
        return d
    }

    fun logisticsBudgetM(team: Team): Double = when (team.tier) { 0 -> 30.0; 1 -> 25.0; else -> 22.0 }

    // NPC upgrade schedule: gains rounded to complete upgrades before each round
    fun npcUpgradesBefore(team: Team, roundIdx: Int): Int {
        return (team.npcUpgradeCount * roundIdx / rounds.size)
    }

    fun npcGainBefore(team: Team, roundIdx: Int): Double {
        if (team.npcUpgradeCount == 0) return 0.0
        return team.npcUpgradeGain * npcUpgradesBefore(team, roundIdx) / team.npcUpgradeCount
    }

    fun playerUpgradeGain(bought: Collection<String>): Double {
        return bought.sumOf { upgradeById[it]?.gainSec ?: 0.0 }
    }

    fun driverName(id: String): String = when (id) {
        PLAYER_ID -> PLAYER_NAME
        else -> driverById[id]?.name ?: id
    }

    fun driverCode(id: String): String = when (id) {
        PLAYER_ID -> PLAYER_CODE
        else -> driverById[id]?.code ?: id.take(3).uppercase()
    }

    fun driverTeam(id: String, playerTeamId: String): String = when (id) {
        PLAYER_ID -> playerTeamId
        else -> driverById[id]?.teamId ?: playerTeamId
    }

    fun driverDelta(id: String): Double = when (id) {
        PLAYER_ID -> 0.0
        else -> driverById[id]?.delta ?: 0.0
    }

    fun driverNumber(id: String, playerNumber: Int = 99): Int = when (id) {
        PLAYER_ID -> playerNumber
        else -> driverById[id]?.number ?: 0
    }

    /** All 22 drivers in the field once the player replaces one seat at his team. */
    fun activeDriverIds(teamId: String, teammateId: String): List<String> {
        val out = ArrayList<String>()
        for (t in teams) {
            if (t.id == teamId) {
                out.add(PLAYER_ID)
                out.add(teammateId)
            } else {
                out.addAll(t.driverIds)
            }
        }
        return out
    }

    /** Prize money not modelled; simple points scoring. */
    fun pointsFor(pos: Int): Int = if (pos in 1..POINTS_TABLE.size) POINTS_TABLE[pos - 1] else 0
}
